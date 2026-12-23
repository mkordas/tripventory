package io.tripventory.aviation.application

import io.tripventory.aviation.infrastructure.wingbits.Wingbits
import io.tripventory.geography.domain.Airport
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WingbitsTest {
    private val bcn = Airport(UUID.randomUUID(), "BCN", "LEBL", "El Prat", "Barcelona", "Spain", 41.2974, 2.0833, "ACTIVE", "Europe/Madrid")
    private val hel = Airport(UUID.randomUUID(), "HEL", "EFHK", "Helsinki", "Helsinki", "Finland", 60.3172, 24.9633, "ACTIVE", "Europe/Helsinki")
    private val builder = RestClient.builder().baseUrl("https://example.org/api")
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val day = Instant.parse("2026-12-22T10:00:00Z")
    private val provider = Wingbits(builder.build(), Clock.fixed(day.plusSeconds(18000), ZoneOffset.UTC))
    private val date = day.atZone(ZoneOffset.UTC).toLocalDate()
    private val context = LiveFlightLookupContext(
        LiveFlightKey("AY1", date, "BCN", "HEL", day), bcn, hel, day, day.plusSeconds(14400), "COMPLETED", date, true
    )
    private val path = """{"flight":{"id":"a12bcd","name":"FIN1","path":[
        {"timestamp":${day.plusSeconds(14400).toEpochMilli()},"latitude":60.317,"longitude":24.96,"altitude":1},
        {"timestamp":${day.epochSecond},"latitude":41.297,"longitude":2.08,"altitude":1}
    ]}}"""

    @Test
    fun manualSearchResolvesFreshAircraft() {
        server.expect(requestTo("https://example.org/api/flights/search?query=AY1")).andRespond(
            withSuccess("""{"flight":{"h":"A12BCD","ra":"2026-12-22T14:59:30Z"}}""", MediaType.APPLICATION_JSON)
        )
        assertNull(provider.fetch(context.copy(historical = false)))
        assertEquals("a12bcd", provider.resolveAircraft(context.key))
        server.verify()
    }

    @Test
    fun boundPathNeedsNoLiveSearchAndAcceptsSecondsAndMillis() {
        server.expect(requestTo("https://example.org/api/flights/a12bcd/path")).andRespond(
            withSuccess(path, MediaType.APPLICATION_JSON)
        )
        val points = provider.fetch(context.copy(boundAircraft = "a12bcd"))!!.historicalTrack
        assertEquals(listOf(day, day.plusSeconds(14400)), points.map { it.recordedAt })
        server.verify()
    }

    @Test
    fun rejectsWrongAircraftOrReversedLeg() {
        server.expect { }.andRespond(withSuccess(path, MediaType.APPLICATION_JSON))
        server.expect { }.andRespond(withSuccess(path, MediaType.APPLICATION_JSON))
        assertNull(provider.fetch(context.copy(boundAircraft = "b12bcd")))
        assertNull(provider.fetch(context.copy(boundAircraft = "a12bcd", origin = hel, destination = bcn)))
        server.verify()
    }
}
