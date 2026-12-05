package io.tripventory.geography.application

import io.tripventory.geography.domain.Airport
import io.tripventory.geography.infrastructure.weather.NoaaAviationWeatherClient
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
import kotlin.test.assertNull

class AirportWeatherServiceTest {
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
    fun `parses METAR and TAF payloads and caches positive responses for 5 minutes`() {
        val builder = RestClient.builder().baseUrl("https://aviationweather.gov")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/metar?ids=EPKK&format=json"))
            .andRespond(
                withSuccess(
                    """[{"obsTime":1764943200,"temp":4.5,"wdir":250,"wspd":11,"visib":"10+","fltCat":"VFR","rawOb":"EPKK 051400Z 25011KT 9999 FEW030 05/01 Q1018"}]""",
                    MediaType.APPLICATION_JSON
                )
            )
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/taf?ids=EPKK&format=json"))
            .andRespond(
                withSuccess(
                    """[{"rawTAF":"TAF EPKK 051100Z 0512/0612 24010KT CAVOK"}]""",
                    MediaType.APPLICATION_JSON
                )
            )

        val clock = MutableClock(Instant.parse("2026-12-05T14:05:00Z"))
        val service = AirportWeatherService(NoaaAviationWeatherClient(builder.build()), clock)

        val first = service.current(krk)
        val cached = service.current(krk)

        assertEquals(first, cached)
        assertEquals(4.5, first?.temperatureC)
        assertEquals(250, first?.windDirectionDegrees)
        assertEquals(11, first?.windSpeedKnots)
        assertEquals("10+", first?.visibilityStatuteMiles)
        assertEquals("VFR", first?.flightCategory)
        assertEquals("EPKK 051400Z 25011KT 9999 FEW030 05/01 Q1018", first?.metarRaw)
        assertEquals("TAF EPKK 051100Z 0512/0612 24010KT CAVOK", first?.tafRaw)
        server.verify()
    }

    @Test
    fun `caches unavailable empty NOAA station responses for 5 minutes without repeated outbound requests`() {
        val builder = RestClient.builder().baseUrl("https://aviationweather.gov")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/metar?ids=EPKK&format=json"))
            .andRespond(withNoContent())
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/taf?ids=EPKK&format=json"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))

        val clock = MutableClock(Instant.parse("2026-12-05T14:05:00Z"))
        val service = AirportWeatherService(NoaaAviationWeatherClient(builder.build()), clock)

        assertNull(service.current(krk))
        clock.advanceSeconds(120)
        assertNull(service.current(krk))

        server.verify()
    }

    @Test
    fun `applies short 30 second negative backoff on NOAA errors before retrying`() {
        val builder = RestClient.builder().baseUrl("https://aviationweather.gov")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/metar?ids=EPKK&format=json"))
            .andRespond(withServerError())
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/taf?ids=EPKK&format=json"))
            .andRespond(withServerError())
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/metar?ids=EPKK&format=json"))
            .andRespond(withSuccess("""[{"temp":2.0,"rawOb":"EPKK 051406Z"}]""", MediaType.APPLICATION_JSON))
        server.expect(ExpectedCount.once(), requestTo("https://aviationweather.gov/api/data/taf?ids=EPKK&format=json"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))

        val clock = MutableClock(Instant.parse("2026-12-05T14:05:00Z"))
        val service = AirportWeatherService(NoaaAviationWeatherClient(builder.build()), clock)

        assertNull(service.current(krk))
        clock.advanceSeconds(10)
        assertNull(service.current(krk))
        clock.advanceSeconds(25)
        val recovered = service.current(krk)
        assertEquals(2.0, recovered?.temperatureC)
        server.verify()
    }

    @Test
    fun `returns null immediately when airport has no ICAO station code`() {
        val builder = RestClient.builder().baseUrl("https://aviationweather.gov")
        val server = MockRestServiceServer.bindTo(builder).build()
        val service = AirportWeatherService(NoaaAviationWeatherClient(builder.build()))
        assertNull(service.current(krk.copy(icaoCode = null)))
        server.verify()
    }

    private class MutableClock(private var current: Instant) : Clock() {
        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }

        override fun getZone(): ZoneId = ZoneId.of("UTC")
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current
    }
}
