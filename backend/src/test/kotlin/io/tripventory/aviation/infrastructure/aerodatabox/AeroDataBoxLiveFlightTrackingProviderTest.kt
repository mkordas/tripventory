package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.domain.Airport
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AeroDataBoxLiveFlightTrackingProviderTest {
    private val origin = Airport(UUID.randomUUID(), "BCN", "LEBL", "El Prat", "Barcelona", "Spain", 41.2974, 2.0833, "ACTIVE", "Europe/Madrid")
    private val dest = Airport(UUID.randomUUID(), "HEL", "EFHK", "Helsinki", "Helsinki", "Finland", 60.3172, 24.9633, "ACTIVE", "Europe/Helsinki")
    private val context = LiveFlightLookupContext(
        key = LiveFlightKey("AY1654", LocalDate.parse("2026-12-22"), "BCN", "HEL", Instant.parse("2026-12-22T10:00:00Z")),
        origin = origin,
        destination = dest,
        scheduledDepartureAt = Instant.parse("2026-12-22T10:00:00Z"),
        scheduledArrivalAt = Instant.parse("2026-12-22T14:00:00Z"),
        flightStatus = "PLANNED",
        departureLocalDate = LocalDate.parse("2026-12-22")
    )

    @Test
    fun `board lookup returns revised local time and timestamped position for the selected leg`() {
        val builder = RestClient.builder().baseUrl("https://api.example.test")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(method(HttpMethod.GET)).andRespond(withSuccess(
            """[{"number":"AY 1654","status":"EnRoute",
                "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"2026-12-22 10:00Z"},"gate":"G8"},
                "arrival":{"airport":{"iata":"HEL"},"revisedTime":{"local":"2026-12-22 16:15+02:00"}},
                "location":{"lat":48.85,"lon":8.12,"reportedAtUtc":"2026-12-22T12:00:00Z"}}]""",
            MediaType.APPLICATION_JSON
        ))
        val provider = AeroDataBoxLiveFlightTrackingProvider(fakeAeroDataBoxClient(builder.build()))
        val radar = assertNotNull(provider.boardRadar(context.key, context.departureLocalDate))
        assertEquals("G8", radar.departureGate)
        assertEquals("2026-12-22 16:15+02:00", radar.arrivalLocal)
        assertEquals("2026-12-22T12:00:00Z", radar.observedAt)
        assertEquals(48.85, radar.latitude)
        assertEquals(false, radar.automaticRefresh)
        assertEquals("AeroDataBox", radar.sourceCode)
        server.verify()
    }

    @Test
    fun `parses live aircraft position, telemetry, registration and revised arrival`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/AY1654/2026-12-22?dateLocalRole=Departure&withAircraftImage=false&withLocation=true&withFlightPlan=false"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(
                withSuccess(
                    """[{
                        "number":"AY 1654",
                        "status":"EnRoute",
                        "aircraft":{"reg":"OH-LWB"},
                        "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"2026-12-22T10:00:00Z"},"runwayTime":{"utc":"2026-12-22T10:08:00Z"}},
                        "arrival":{"airport":{"iata":"HEL"},"revisedTime":{"utc":"2026-12-22T14:15:00Z"}},
                        "location":{
                            "lat":48.85,"lon":8.12,
                            "altitude":{"meter":10970},
                            "groundSpeed":{"kmPerHour":842},
                            "track":{"deg":36.5},
                            "vSpeed":{"meterPerSecond":0.2},
                            "reportedAtUtc":"2026-12-22T12:00:00Z"
                        }
                    }]""",
                    MediaType.APPLICATION_JSON
                )
            )

        val observation = AeroDataBoxLiveFlightTrackingProvider(fakeAeroDataBoxClient(builder.build())).fetch(context)
        assertNotNull(observation)
        assertEquals("AERODATABOX", observation.providerCode)
        assertEquals("ENROUTE", observation.operationalStatus)
        assertEquals(48.85, observation.latitude)
        assertEquals(8.12, observation.longitude)
        assertEquals(10970, observation.altitudeMeters)
        assertEquals(842, observation.groundSpeedKmh)
        assertEquals(36.5, observation.headingDegrees)
        assertEquals("OH-LWB", observation.aircraftRegistration)
        assertEquals(Instant.parse("2026-12-22T14:15:00Z"), observation.revisedArrivalAt)
        server.verify()
    }

    @Test
    fun `parses diverted destination when status is diverted`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/AY1654/2026-12-22?dateLocalRole=Departure&withAircraftImage=false&withLocation=true&withFlightPlan=false"))
            .andRespond(
                withSuccess(
                    """[{
                        "number":"AY 1654","status":"Diverted",
                        "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"2026-12-22T10:00:00Z"}},
                        "arrival":{"airport":{"iata":"TLL"}}
                    }]""",
                    MediaType.APPLICATION_JSON
                )
            )

        val obs = AeroDataBoxLiveFlightTrackingProvider(fakeAeroDataBoxClient(builder.build())).fetch(context)
        assertNotNull(obs)
        assertEquals("DIVERTED", obs.operationalStatus)
        assertEquals("TLL", obs.actualDestinationIata)
        assertNull(obs.latitude)
    }

    @Test
    fun `selects nearest timed route and rejects ambiguous or unverified sectors`() {
        fun lookup(vararg items: String): io.tripventory.aviation.application.LiveFlightObservation? {
            val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
            val server = MockRestServiceServer.bindTo(builder).build()
            server.expect(requestTo("https://api.aerodatabox.com/flights/number/AY1654/2026-12-22?dateLocalRole=Departure&withAircraftImage=false&withLocation=true&withFlightPlan=false"))
                .andRespond(withSuccess(items.joinToString(",", "[", "]"), MediaType.APPLICATION_JSON))
            return AeroDataBoxLiveFlightTrackingProvider(fakeAeroDataBoxClient(builder.build())).fetch(context)
                .also { server.verify() }
        }

        fun leg(time: String, reg: String, destination: String = "HEL", status: String = "EnRoute", number: String = "AY 1654") =
            """{"number":"$number","status":"$status","aircraft":{"reg":"$reg"},
                "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"$time"}},
                "arrival":{"airport":{"iata":"$destination"}}}"""
        val sameRouteLater = leg("2026-12-22T12:00:00Z", "LATER")
        val ownLeg = leg("2026-12-22T10:00:00Z", "MATCH")
        assertEquals("MATCH", lookup(sameRouteLater, ownLeg)?.aircraftRegistration)
        assertNull(lookup(sameRouteLater))
        val rounded = leg("2026-12-22T10:01:00Z", "ROUNDED")
        assertEquals("ROUNDED", lookup(rounded)?.aircraftRegistration)
        assertEquals("MATCH", lookup(rounded, ownLeg)?.aircraftRegistration)
        assertNull(lookup(ownLeg, leg("2026-12-22T10:00:00Z", "AMBIGUOUS")))
        assertNull(lookup(leg("2026-12-23T10:00:00Z", "OTHER-DAY")))
        assertNull(lookup(leg("2026-12-22T10:00:00Z", "OTHER-ROUTE", "TLL")))
        assertNull(lookup(leg("2026-12-22T16:01:00Z", "TOO-LATE", "TLL", "Diverted")))
        assertNull(lookup(leg("2026-12-22T10:00:00Z", "OTHER-NUMBER", number = "AY 999")))
    }

    @Test
    fun `propagates rate limit as ServiceUnavailableException for graceful degradation`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/AY1654/2026-12-22?dateLocalRole=Departure&withAircraftImage=false&withLocation=true&withFlightPlan=false"))
            .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS))

        assertFailsWith<ServiceUnavailableException> {
            AeroDataBoxLiveFlightTrackingProvider(fakeAeroDataBoxClient(builder.build())).fetch(context)
        }
    }
}
