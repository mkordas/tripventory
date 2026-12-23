package io.tripventory.aviation.application

import io.tripventory.aviation.infrastructure.fr24.Flightradar24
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

class FlightradarTest {
    private val bcn = Airport(UUID.randomUUID(), "BCN", "LEBL", "El Prat", "Barcelona", "Spain", 41.2974, 2.0833, "ACTIVE", "Europe/Madrid")
    private val hel = Airport(UUID.randomUUID(), "HEL", "EFHK", "Helsinki", "Helsinki", "Finland", 60.3172, 24.9633, "ACTIVE", "Europe/Helsinki")
    private val builder = RestClient.builder().baseUrl("https://example.org/api")
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val day = Instant.parse("2026-12-22T10:00:00Z")
    private val provider = Flightradar24(builder.build(), Clock.fixed(day.plusSeconds(18000), ZoneOffset.UTC))
    private val date = day.atZone(ZoneOffset.UTC).toLocalDate()
    private val context = LiveFlightLookupContext(
        LiveFlightKey("AY1", date, "BCN", "HEL", day), bcn, hel, day, day.plusSeconds(14400), "COMPLETED", date, true
    )
    private val row = """{"fr24_id":"abc","flight":"AY1","orig_icao":"LEBL","dest_icao":"EFHK",
        "datetime_takeoff":"2026-12-22T10:00:00","datetime_landed":"2026-12-22T14:00:00Z"}"""

    @Test
    fun rejectsAmbiguityAndNeverPolls() {
        server.expect { }.andRespond(withSuccess("""{"data":[$row,$row]}""", MediaType.APPLICATION_JSON))
        assertNull(provider.fetch(context.copy(historical = false)))
        assertNull(provider.fetch(context))
        server.verify()
    }

    @Test
    fun convertsAndOrdersMatchedTrack() {
        server.expect { }.andRespond(withSuccess("""{"data":[$row]}""", MediaType.APPLICATION_JSON))
        server.expect(requestTo("https://example.org/api/flight-tracks?flight_id=abc")).andRespond(
            withSuccess("""[{"fr24_id":"abc","tracks":[
                {"timestamp":"2026-12-22T13:59:00Z","lat":60,"lon":25},
                {"timestamp":"2026-12-22T10:00:00Z","lat":41,"lon":2,"alt":1000,"gspeed":100}
            ]}]""", MediaType.APPLICATION_JSON)
        )
        val points = provider.fetch(context)!!.historicalTrack
        assertEquals(2, points.size)
        assertEquals(305, points.first().altitudeMeters)
        assertEquals(185, points.first().groundSpeedKmh)
        server.verify()
    }
}
