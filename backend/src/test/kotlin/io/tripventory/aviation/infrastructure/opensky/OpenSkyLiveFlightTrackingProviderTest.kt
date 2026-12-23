package io.tripventory.aviation.infrastructure.opensky

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.infrastructure.aerodatabox.AeroDataBoxConfiguration
import io.tripventory.aviation.infrastructure.demo.LiveFlightTrackingFallbackConfiguration
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import org.mockito.Mockito.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenSkyLiveFlightTrackingProviderTest {
    private val baseUrl = "https://opensky-network.org/api"
    private val lookup = AirlineIcaoLookup.fromClasspath()
    private val origin = Airport(UUID.randomUUID(), "BCN", "LEBL", "El Prat", "Barcelona", "Spain", 41.2974, 2.0833, "ACTIVE", "Europe/Madrid")
    private val dest = Airport(UUID.randomUUID(), "HEL", "EFHK", "Helsinki", "Helsinki", "Finland", 60.3172, 24.9633, "ACTIVE", "Europe/Helsinki")

    private fun activeContext() = LiveFlightLookupContext(
        key = LiveFlightKey(
            "AY1654",
            LocalDate.parse("2026-12-22"),
            "BCN",
            "HEL",
            Instant.parse("2026-12-22T10:00:00Z")
        ),
        origin = origin,
        destination = dest,
        scheduledDepartureAt = Instant.parse("2026-12-22T10:00:00Z"),
        scheduledArrivalAt = Instant.parse("2026-12-22T14:00:00Z"),
        flightStatus = "PLANNED",
        departureLocalDate = LocalDate.parse("2026-12-22")
    )

    private fun anonymousClient(restClient: RestClient): OpenSkyClient =
        OpenSkyClient(
            apiClient = restClient,
            tokenClient = null,
            properties = OpenSkyProperties().apply { allowAnonymous = true },
            metrics = SimpleMeterRegistry()
        )

    @Test
    fun `discovers live flight via bounding box then checks cached airframe still flies the same callsign`() {
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        val builder = RestClient.builder().baseUrl(baseUrl)
        val server = MockRestServiceServer.bindTo(builder).build()

        server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/states/all?lamin=")))
            .andRespond(
                withSuccess(
                    """{
                        "time": 1797940800,
                        "states": [
                            ["461f9a", "FIN1654 ", "Finland", 1797940790, 1797940795, 11.2, 51.8, 10668.0, false, 235.0, 38.5, 0.5, null, 10800.0]
                        ]
                    }""",
                    MediaType.APPLICATION_JSON
                )
            )
        server.expect(requestTo("$baseUrl/states/all?icao24=461f9a"))
            .andRespond(
                withSuccess(
                    """{
                        "time": 1797940799,
                        "states": [
                            ["461f9a", "FIN1654 ", "Finland", 1797940795, 1797940797, 11.5, 52.1, 10700.0, false, 240.0, 37.0, 0.0, null, 10820.0]
                        ]
                    }""",
                    MediaType.APPLICATION_JSON
                )
            )

        val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)

        val first = assertNotNull(provider.fetch(activeContext()))
        assertEquals("OPENSKY", first.providerCode)
        assertEquals("ENROUTE", first.operationalStatus)
        assertEquals(51.8, first.latitude)
        assertEquals(11.2, first.longitude)
        assertEquals(10668, first.altitudeMeters)
        assertEquals(846, first.groundSpeedKmh) // 235 m/s * 3.6
        assertEquals(38.5, first.headingDegrees)
        assertEquals(0.5, first.verticalSpeedMps)
        assertTrue(first.historicalTrack.isEmpty(), "An airframe's latest track is not proof of this leg")

        val second = assertNotNull(provider.fetch(activeContext()))
        assertEquals(52.1, second.latitude)
        assertEquals(864, second.groundSpeedKmh)
        assertTrue(second.historicalTrack.isEmpty())

        server.verify()
    }

    @Test
    fun `fetches completed flight departure record and historical track with null ground speed`() {
        verifyHistoricalTrack("COMPLETED")
    }

    @Test
    fun `landed diversion uses historical search with the actual airport`() {
        verifyHistoricalTrack("DIVERTED")
    }

    @Test
    fun `matches a historical flight delayed beyond the scheduled search window`() {
        verifyHistoricalTrack("COMPLETED", delaySeconds = 3 * 3600L)
    }

    private fun verifyHistoricalTrack(status: String, delaySeconds: Long = 0L) {
        val dep = Instant.parse("2026-12-20T10:00:00Z")
        val arr = Instant.parse("2026-12-20T14:00:00Z")
        val actualDep = dep.plusSeconds(delaySeconds)
        val actualArr = arr.plusSeconds(delaySeconds)
        val firstSeen = actualDep.plusSeconds(480).epochSecond
        val lastSeen = actualArr.minusSeconds(300).epochSecond
        val midEpoch = firstSeen + (lastSeen - firstSeen) / 2L
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)

        val builder = RestClient.builder().baseUrl(baseUrl)
        val server = MockRestServiceServer.bindTo(builder).build()

        val begin = actualDep.minusSeconds(3600).epochSecond
        val end = actualDep.plusSeconds(3600).epochSecond
        server.expect(requestTo("$baseUrl/flights/departure?airport=LEBL&begin=$begin&end=$end"))
            .andRespond(
                withSuccess(
                    """[
                        {
                            "icao24": "461f9a",
                            "firstSeen": $firstSeen,
                            "estDepartureAirport": "LEBL",
                            "lastSeen": $lastSeen,
                            "estArrivalAirport": "EFHK",
                            "callsign": "FIN1654 "
                        }
                    ]""",
                    MediaType.APPLICATION_JSON
                )
            )
        server.expect(requestTo("$baseUrl/tracks/all?icao24=461f9a&time=$midEpoch"))
            .andRespond(
                withSuccess(
                    """{
                        "icao24": "461f9a",
                        "callsign": "FIN1654 ",
                        "path": [
                            [${firstSeen - 1}, 41.0, 2.0, 120.0, 45.0, false],
                            [$firstSeen, 41.297, 2.083, 150.0, 45.0, false],
                            [$midEpoch, 51.0, 12.0, 11000.0, 35.0, false],
                            [$lastSeen, 60.317, 24.963, 100.0, 22.0, true],
                            [${lastSeen + 1}, 60.0, 24.0, 120.0, 22.0, false]
                        ]
                    }""",
                    MediaType.APPLICATION_JSON
                )
            )

        val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
        val base = activeContext()
        val completedContext = base.copy(
            key = base.key.copy(scheduledDepartureAt = dep),
            scheduledDepartureAt = dep,
            scheduledArrivalAt = arr,
            flightStatus = status,
            historical = status == "DIVERTED",
            actualDepartureAt = actualDep.takeIf { delaySeconds != 0L },
            actualArrivalAt = actualArr.takeIf { delaySeconds != 0L }
        )
        val observation = assertNotNull(provider.fetch(completedContext))
        assertEquals("OPENSKY", observation.providerCode)
        assertNull(observation.operationalStatus)
        assertNull(observation.runwayDepartureAt)
        assertNull(observation.runwayArrivalAt)
        assertNull(observation.observedAt)
        assertEquals(3, observation.historicalTrack.size)
        assertTrue(observation.historicalTrack.all { it.groundSpeedKmh == null })
        assertNull(observation.groundSpeedKmh)
        assertEquals(60.317, observation.historicalTrack.last().latitude)
        assertEquals(24.963, observation.historicalTrack.last().longitude)

        server.verify()
    }

    @Test
    fun `returns null when historical flight is absent in the exact departure lookup`() {
        val dep = Instant.parse("2026-12-20T10:00:00Z")
        val arr = Instant.parse("2026-12-20T14:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        val builder = RestClient.builder().baseUrl(baseUrl)
        val server = MockRestServiceServer.bindTo(builder).build()

        server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/flights/departure?airport=LEBL")))
            .andRespond(withStatus(HttpStatus.NOT_FOUND))

        val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
        val base = activeContext()
        val result = provider.fetch(
            base.copy(
                key = base.key.copy(scheduledDepartureAt = dep),
                scheduledDepartureAt = dep,
                scheduledArrivalAt = arr,
                flightStatus = "COMPLETED"
            )
        )
        assertNull(result)
        server.verify()
    }

    @Test
    fun `rejects wrong route timing and ambiguous historical records before any track request`() {
        val dep = Instant.parse("2026-12-20T10:00:00Z")
        val arr = Instant.parse("2026-12-20T14:00:00Z")
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        val context = activeContext().copy(scheduledDepartureAt = dep, scheduledArrivalAt = arr, flightStatus = "COMPLETED")
        fun record(id: String, destination: String, first: Long, last: Long) =
            """{"icao24":"$id","callsign":"FIN1654","estDepartureAirport":"LEBL",
                "estArrivalAirport":"$destination","firstSeen":$first,"lastSeen":$last}"""
        fun untouchedTrack(vararg rows: String) {
            val builder = RestClient.builder().baseUrl(baseUrl)
            val server = MockRestServiceServer.bindTo(builder).build()
            server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/flights/departure?airport=LEBL")))
                .andRespond(withSuccess(rows.joinToString(",", "[", "]"), MediaType.APPLICATION_JSON))
            val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
            assertNull(provider.fetch(context))
            server.verify()
        }
        untouchedTrack(record("461f9a", "EDDF", dep.epochSecond, arr.epochSecond),
            record("461f9b", "EFHK", dep.epochSecond + 7200, arr.epochSecond + 7200))
        untouchedTrack(record("461f9a", "EFHK", dep.epochSecond, arr.epochSecond),
            record("461f9b", "EFHK", dep.epochSecond, arr.epochSecond))
    }

    @Test
    fun `ground observation does not mean arrival and cached airframe with changed callsign is rejected`() {
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        val builder = RestClient.builder().baseUrl(baseUrl)
        val server = MockRestServiceServer.bindTo(builder).build()
        fun vector(callsign: String, positionTime: String = "1797940790"): String =
            """{"states":[["461f9a","$callsign","Finland",$positionTime,1797940795,11.2,51.8,100.0,true,0.0,38.5,0.0]]}"""
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/states/all?lamin=")))
            .andRespond(withSuccess(vector("FIN1654"), MediaType.APPLICATION_JSON))
        server.expect(requestTo("$baseUrl/states/all?icao24=461f9a"))
            .andRespond(withSuccess(vector("FIN9999"), MediaType.APPLICATION_JSON))
        server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/states/all?lamin=")))
            .andRespond(withSuccess(vector("FIN1654", "null"), MediaType.APPLICATION_JSON))
        val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
        val first = assertNotNull(provider.fetch(activeContext()))
        assertNull(first.operationalStatus)
        assertNull(first.runwayArrivalAt)
        assertNull(provider.fetch(activeContext()))
        assertNull(provider.fetch(activeContext()), "Fresh last contact does not prove a fresh position")
        server.verify()
    }

    @Test
    fun `unknown surface status keeps a fresh position without asserting airborne status`() {
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        for (onGround in listOf("null", "\"false\"", "0")) {
            val builder = RestClient.builder().baseUrl(baseUrl)
            val server = MockRestServiceServer.bindTo(builder).build()
            server.expect(requestTo(org.hamcrest.Matchers.startsWith("$baseUrl/states/all?lamin=")))
                .andRespond(withSuccess(liveStatePayload(11.2, 51.8, onGround), MediaType.APPLICATION_JSON))
            val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
            val observed = assertNotNull(provider.fetch(activeContext()))
            assertEquals(51.8, observed.latitude)
            assertNotNull(observed.observedAt)
            assertNull(observed.operationalStatus, "Malformed on_ground=$onGround is not an airborne observation")
            server.verify()
        }
    }

    @Test
    fun `antimeridian matching requires both search boxes to return state arrays`() {
        val clock = Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC)
        val context = activeContext().copy(
            origin = origin.copy(latitude = 0.0, longitude = 177.5),
            destination = dest.copy(latitude = 0.0, longitude = -179.5)
        )
        for (secondBox in listOf(null, "{}", """{"states":null}""", """{"states":[]}""")) {
            val builder = RestClient.builder().baseUrl(baseUrl)
            val server = MockRestServiceServer.bindTo(builder).build()
            server.expect(requestTo(org.hamcrest.Matchers.containsString("lomax=180.0000")))
                .andRespond(withSuccess(liveStatePayload(179.5, 0.0, "false"), MediaType.APPLICATION_JSON))
            server.expect(requestTo(org.hamcrest.Matchers.containsString("lomin=-180.0000"))).andRespond(
                if (secondBox == null) withStatus(HttpStatus.NOT_FOUND)
                else withSuccess(secondBox, MediaType.APPLICATION_JSON)
            )
            val provider = OpenSkyLiveFlightTrackingProvider(anonymousClient(builder.build()), lookup, clock)
            val observed = provider.fetch(context)
            if (secondBox == """{"states":[]}""") {
                assertEquals(179.5, assertNotNull(observed).longitude)
            } else {
                assertNull(observed, "Incomplete state box must not prove callsign uniqueness")
            }
            server.verify()
        }
    }

    private fun liveStatePayload(longitude: Double, latitude: Double, onGround: String): String =
        """{"states":[["461f9a","FIN1654","Finland",1797940790,1797940795,$longitude,$latitude,10000.0,
            $onGround,240.0,37.0,0.0]]}"""

    @Test
    fun `spring context refuses OpenSky without prior written permission configured`() {
        ApplicationContextRunner().withUserConfiguration(OpenSkyConfiguration::class.java)
            .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
            .withBean(Clock::class.java, { Clock.systemUTC() })
            .withPropertyValues("tripventory.flight.opensky.enabled=true", "tripventory.flight.opensky.allow-anonymous=true")
            .run { ctx ->
                assertNotNull(ctx.startupFailure)
                assertTrue(generateSequence(ctx.startupFailure) { it.cause }.any {
                    it.message?.contains("requires prior written agreement") == true
                })
            }
    }

    @Test
    fun `spring context prefers opensky over fallback and aerodatabox live tracking`() {
        val runner = ApplicationContextRunner()
            .withUserConfiguration(
                OpenSkyConfiguration::class.java,
                AeroDataBoxConfiguration::class.java,
                LiveFlightTrackingFallbackConfiguration::class.java
            )
            .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
            .withBean(Clock::class.java, { Clock.systemUTC() })
            .withBean(AirportCatalogService::class.java, { mock(AirportCatalogService::class.java) })
            .withBean(org.springframework.jdbc.core.JdbcTemplate::class.java, { mock(org.springframework.jdbc.core.JdbcTemplate::class.java) })

        runner.withPropertyValues(
            "tripventory.flight.opensky.enabled=true",
            "tripventory.flight.opensky.written-agreement-confirmed=true",
            "tripventory.flight.opensky.client-id=synth-client",
            "tripventory.flight.opensky.client-secret=synth-secret",
            "tripventory.local.demo-data.enabled=true"
        ).run { ctx ->
            assertEquals(1, ctx.getBeansOfType(LiveFlightTrackingProvider::class.java).size)
            assertIs<OpenSkyLiveFlightTrackingProvider>(ctx.getBean(LiveFlightTrackingProvider::class.java))
        }

        runner.withPropertyValues(
            "tripventory.flight.opensky.enabled=true",
            "tripventory.flight.opensky.written-agreement-confirmed=true",
            "tripventory.flight.opensky.allow-anonymous=true",
            "tripventory.flight.aerodatabox.enabled=true",
            "tripventory.flight.aerodatabox.api-key=synth-key",
            "tripventory.flight.aerodatabox.quota-requests=100",
            "tripventory.flight.aerodatabox.quota-window=1d",
            "tripventory.flight.aerodatabox.min-request-interval=100ms"
        ).run { ctx ->
            assertEquals(1, ctx.getBeansOfType(LiveFlightTrackingProvider::class.java).size)
            assertIs<OpenSkyLiveFlightTrackingProvider>(ctx.getBean(LiveFlightTrackingProvider::class.java))
        }
    }
}
