package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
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
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Flight-number lookup against a stubbed provider response; CI never calls the live service. */
class AeroDataBoxFlightNumberSearchTest {
    private val catalog = AirportCatalogService(object : AirportCatalog {
        private val airports = mapOf("BSL" to airport("BSL", "Europe/Paris"), "KRK" to airport("KRK", "Europe/Warsaw"))
        override fun findByIataCode(iataCode: String): Airport? = airports[iataCode]
        override fun search(query: String, limit: Int, languageTag: String): List<Airport> = airports.values.take(limit)
    })

    private fun provider(builder: RestClient.Builder) =
        AeroDataBoxFlightSearchProvider(builder.build(), AeroDataBoxProperties(enabled = true, apiKey = "test"), catalog, SimpleMeterRegistry())

    @Test
    fun `maps every leg of a flight number on a date and strips spaces from the number`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/DS1283/2026-11-30?dateLocalRole=Departure&withAircraftImage=false&withLocation=false"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(
                withSuccess(
                    """[{"number":"DS 1283","airline":{"iata":"DS"},"aircraft":{"modelCode":"A320"},
                        "departure":{"airport":{"iata":"BSL"},"scheduledTime":{"local":"2026-11-30T17:20","utc":"2026-11-30T16:20:00Z"}},
                        "arrival":{"airport":{"iata":"KRK"},"scheduledTime":{"local":"2026-11-30T19:10","utc":"2026-11-30T18:10:00Z"}}},
                       {"number":"DS 1283","departure":{"airport":{"iata":"ZZZ"}},"arrival":{"airport":{"iata":"KRK"}}}]""",
                    MediaType.APPLICATION_JSON
                )
            )

        val result = provider(builder).searchByNumber("DS1283", LocalDate.parse("2026-11-30"))

        assertEquals(1, result.size, "the leg with an airport outside the catalogue is skipped, never guessed")
        assertEquals("DS1283", result.single().flightNumber)
        assertEquals("BSL", result.single().originIata)
        assertEquals("KRK", result.single().destinationIata)
        server.verify()
    }

    @Test
    fun `provider failure is reported as unavailable`() {
        val builder = RestClient.builder().baseUrl("https://api.aerodatabox.com")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/DS1283/2026-11-30?dateLocalRole=Departure&withAircraftImage=false&withLocation=false"))
            .andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        server.expect(requestTo("https://api.aerodatabox.com/flights/number/DS1283/2026-11-30?dateLocalRole=Departure&withAircraftImage=false&withLocation=false"))
            .andRespond(withStatus(HttpStatus.BAD_GATEWAY))

        assertFailsWith<io.tripventory.common.ServiceUnavailableException> {
            provider(builder).searchByNumber("DS1283", LocalDate.parse("2026-11-30"))
        }
    }

    private fun airport(code: String, zone: String) = Airport(
        geoEntityId = UUID.nameUUIDFromBytes(code.encodeToByteArray()), iataCode = code, icaoCode = null, name = "$code Airport",
        cityName = null, countryName = null, latitude = null, longitude = null, lifecycleStatus = "ACTIVE", timeZoneId = zone
    )
}
