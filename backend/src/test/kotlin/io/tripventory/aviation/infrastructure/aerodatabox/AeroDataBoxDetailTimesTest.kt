package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.DetailLeg
import io.tripventory.aviation.application.DetailTimesCache
import io.tripventory.aviation.application.FlightDetailTimesProvider
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.FlightDetailTimesDto
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AeroDataBoxDetailTimesTest {
    private val leg = DetailLeg("ZZ123", LocalDate.parse("2024-01-03"), "BCN", "HEL", UUID.randomUUID() to UUID.randomUUID())
    private val row = """{
        "number":"ZZ 123",
        "departure":{"airport":{"iata":"BCN"},"scheduledTime":{"utc":"2024-01-02 23:05Z"},
            "revisedTime":{"utc":"2024-01-02T23:30Z"},"runwayTime":{"utc":"2024-01-02T23:42Z"}},
        "arrival":{"airport":{"iata":"HEL"},"scheduledTime":{"utc":"2024-01-03T03:00Z"},
            "predictedTime":{"utc":"2024-01-03T03:15Z"}}
    }"""

    private fun lookup(rows: String): FlightDetailTimesDto? {
        val builder = RestClient.builder().baseUrl("https://example.test")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://example.test/flights/number/ZZ123/2024-01-03?dateLocalRole=Departure&withAircraftImage=false&withLocation=false"))
            .andRespond(withSuccess("""{"items":[$rows]}""", MediaType.APPLICATION_JSON))
        val provider = AeroDataBoxDetailTimes(fakeAeroDataBoxClient(builder.build())) {
            assertEquals(leg.airportIds, it)
            ZoneId.of("Europe/Madrid") to ZoneId.of("Europe/Helsinki")
        }
        return provider.lookup(leg).also { server.verify() }
    }

    @Test
    fun separatesScheduleEstimateAndRunwayAcrossMidnight() {
        val result = assertNotNull(lookup(row))
        assertEquals("2024-01-03T00:05", result.scheduledDeparture)
        assertEquals("2024-01-03T00:30", result.revisedDeparture)
        assertEquals("2024-01-03T00:42", result.runwayDeparture)
        assertEquals("2024-01-03T05:15", result.revisedArrival)
        assertNull(result.runwayArrival)
    }

    @Test
    fun rejectsAmbiguityAndWrongIdentity() {
        assertNull(lookup("$row,$row"))
        assertNull(lookup(row.replace("HEL", "AMS")))
        assertNull(lookup(row.replace("ZZ 123", "ZZ 124")))
        assertNull(lookup(row.replace("2024-01-02", "2024-01-01")))
    }

    @Test
    fun briefFailureCooldownThenRefreshAfterFiveMinutes() {
        var clock = Instant.EPOCH
        val cache = DetailTimesCache { clock }
        var calls = 0
        val provider = FlightDetailTimesProvider {
            if (++calls == 1) throw ServiceUnavailableException("offline")
            FlightDetailTimesDto(scheduledDeparture = "2024-01-03T00:05")
        }
        repeat(2) { assertNull(cache.get(leg, provider).scheduledDeparture) }
        assertEquals(1, calls)
        clock = clock.plusSeconds(30)
        repeat(2) { assertNotNull(cache.get(leg, provider).scheduledDeparture) }
        assertEquals(2, calls)
        clock = clock.plusSeconds(300)
        cache.get(leg, provider)
        assertEquals(3, calls)
    }
}
