package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.geography.domain.Airport
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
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
    fun `maps Both direction payload, keeps codeshares on display board, excludes codeshares from delay index, and fetches a fresh board on repeat access`() {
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

        server.expect(ExpectedCount.once(), requestTo(expectedUrl)).andRespond(withNoContent())

        val clock = AeroDataBoxTestClock(Instant.parse("2026-12-05T10:00:00Z")) // 11:00 Europe/Warsaw
        val provider = AeroDataBoxAirportFlightBoardProvider(fakeAeroDataBoxClient(builder.build(), clock), clock)

        val board = provider.load(krk)
        assertNotNull(board)
        assertEquals("AERODATABOX", board.sourceCode)
        assertEquals(2, board.departures.size)
        assertFalse(board.departures[0].isCodeshare)
        assertTrue(board.departures[1].isCodeshare)
        assertEquals("2026-12-05T09:00:00Z", board.departures[0].scheduledDepartureUtc)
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

        clock.advanceSeconds(1)
        val freshBoard = assertNotNull(provider.load(krk))
        assertNotEquals(board.refreshedAt, freshBoard.refreshedAt)
        assertTrue(freshBoard.departures.isEmpty())
        server.verify()
    }

    @Test
    fun `returns null on provider errors and returns empty board without delay index on empty responses`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        val expectedUrl = "https://api.aerodatabox.com/flights/airports/icao/EPKK/2026-12-05T09%3A00/2026-12-05T21%3A00" +
            "?direction=Both&withLeg=true&withCancelled=true&withCodeshared=true&withCargo=false&withPrivate=false"
        server.expect(ExpectedCount.once(), requestTo(expectedUrl))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header(HttpHeaders.RETRY_AFTER, "2"))
        val recoveredUrl = expectedUrl.replace("09%3A00", "09%3A01").replace("21%3A00", "21%3A01")
        server.expect(ExpectedCount.once(), requestTo(recoveredUrl)).andRespond(withNoContent())

        val clock = AeroDataBoxTestClock(Instant.parse("2026-12-05T10:00:00Z"))
        val provider = AeroDataBoxAirportFlightBoardProvider(fakeAeroDataBoxClient(builder.build(), clock), clock)

        assertNull(provider.load(krk))
        assertNull(provider.load(krk))
        clock.advanceSeconds(60)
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
            .withUserConfiguration(AeroDataBoxConfiguration::class.java)
            .run { context ->
                assertFalse(context.containsBean("aeroDataBoxAirportFlightBoardProvider"))
                assertFalse(context.containsBean("aeroDataBoxFlightSearchProvider"))
            }
    }

    @Test
    fun `explicit enablement requires a configured quota`() {
        ApplicationContextRunner()
            .withUserConfiguration(AeroDataBoxConfiguration::class.java)
            .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
            .withBean(JdbcTemplate::class.java, { mock(JdbcTemplate::class.java) })
            .withPropertyValues(
                "tripventory.flight.aerodatabox.enabled=true",
                "tripventory.flight.aerodatabox.api-key=fake-test-key"
            )
            .run { context ->
                val failure = assertNotNull(context.startupFailure)
                val root = generateSequence(failure) { it.cause }.last()
                assertTrue(root.message.orEmpty().contains("AeroDataBox needs a quota"))
                assertFalse(root.message.orEmpty().contains("fake-test-key"))
            }
    }
}
