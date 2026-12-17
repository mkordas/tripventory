package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AviationWeatherClient
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.anything
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@Import(AirportIntelligenceIntegrationTest.OfflineWeatherStubConfiguration::class)
class AirportIntelligenceIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var ourAirportsImportService: OurAirportsImportService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @Test
    fun `OurAirports import enriches V20 columns idempotently and directory includes IATA-less aerodromes while flight autocomplete stays IATA-only`() {
        val csv = """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code,home_link,wikipedia_link
            PL-0001,small_airport,Krakow Pobiednik Airfield,50.0897,20.2019,PL,Kraków,,EPKP,https://aeroklubkrakowski.pl,https://en.wikipedia.org/wiki/Pobiednik
            PL-BADURL,closed,Old Field,50.1000,19.9000,PL,Kraków,,EPXX,javascript:alert(1),ftp://invalid.example
        """.trimIndent()

        val firstSummary = ourAirportsImportService.import(csv)
        assertEquals(2, firstSummary.importedAirports)

        val firstId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE source_ident = 'PL-0001'",
            UUID::class.java
        )

        val secondSummary = ourAirportsImportService.import(csv)
        assertEquals(2, secondSummary.importedAirports)

        val secondId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE source_ident = 'PL-0001'",
            UUID::class.java
        )
        assertEquals(firstId, secondId, "Re-importing the same OurAirports source row must preserve canonical geo_entity_id")

        // Flight autocomplete (/api/v1/airports) remains strictly IATA-only before LIMIT applies.
        val flightAutocomplete = get("/api/v1/airports?query=Pobiednik")
        assertEquals(200, flightAutocomplete.statusCode())
        assertEquals("[]", flightAutocomplete.body())

        val iataBeforeLimit = get("/api/v1/airports?query=Krak%C3%B3w&limit=1")
        assertEquals(200, iataBeforeLimit.statusCode())
        val krkLimited = objectMapper.readTree(iataBeforeLimit.body())
        assertEquals(1, krkLimited.size())
        assertEquals("KRK", krkLimited[0].path("iataCode").asString())

        // Global directory includes aerodromes without IATA code.
        val directoryResponse = get("/api/v1/airports/directory?query=Pobiednik")
        assertEquals(200, directoryResponse.statusCode())
        val directoryJson = objectMapper.readTree(directoryResponse.body())
        assertEquals(1, directoryJson.size())
        assertEquals("PL-0001", directoryJson[0].path("sourceIdent").asString())
        assertEquals("EPKP", directoryJson[0].path("icaoCode").asString())
        assertFalse(directoryJson[0].hasNonNull("iataCode"))

        // Profile lookup works by OurAirports source_ident, ICAO, and IATA, and sanitizes links.
        val byIdent = get("/api/v1/airports/PL-0001")
        assertEquals(200, byIdent.statusCode(), byIdent.body())
        val byIdentJson = objectMapper.readTree(byIdent.body())
        assertEquals("Krakow Pobiednik Airfield", byIdentJson.path("airport").path("name").asString())
        assertEquals("https://aeroklubkrakowski.pl", byIdentJson.path("airport").path("websiteUrl").asString())
        assertEquals("https://en.wikipedia.org/wiki/Pobiednik", byIdentJson.path("airport").path("wikipediaUrl").asString())
        assertTrue(byIdentJson.path("mapUrl").asString().contains("openstreetmap.org"))
        assertFalse(byIdentJson.hasNonNull("weather"), "Empty NOAA response must map to null weather")
        assertFalse(byIdentJson.hasNonNull("flightBoard"), "Disabled AeroDataBox provider must map to null board")

        val byBadScheme = get("/api/v1/airports/PL-BADURL")
        assertEquals(200, byBadScheme.statusCode())
        val byBadSchemeJson = objectMapper.readTree(byBadScheme.body())
        assertEquals("CLOSED", byBadSchemeJson.path("airport").path("lifecycleStatus").asString())
        assertFalse(byBadSchemeJson.path("airport").hasNonNull("websiteUrl"))
        assertFalse(byBadSchemeJson.path("airport").hasNonNull("wikipediaUrl"))

        val krkByIcao = get("/api/v1/airports/EPKK")
        assertEquals(200, krkByIcao.statusCode())
        val krkAirport = objectMapper.readTree(krkByIcao.body()).path("airport")
        assertEquals("KRK", krkAirport.path("iataCode").asString())
        assertEquals("PL", krkAirport.path("countryFlag").path("isoAlpha2").asString())
        assertEquals("🇵🇱", krkAirport.path("countryFlag").path("flagEmoji").asString())
        assertEquals("POL", krkAirport.path("countryFlag").path("mapKey").asString())
        assertFalse(krkByIcao.body().contains("javascript:"))
    }

    @Test
    fun `airport profile exposes the actual annual observation and source instead of generic attribution`() {
        ourAirportsImportService.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            TV-SOURCE,small_airport,Source Test Airfield,50.1,19.9,PL,Krakow,,TVSR
            """.trimIndent()
        )
        val url = "https://doi.org/10.25318/2310025301-eng"
        jdbc.update("UPDATE airport_detail SET annual_passengers = 123, passengers_year = 2025, passengers_source = ? WHERE source_ident = 'TV-SOURCE'", url)
        val profile = get("/api/v1/airports/TV-SOURCE")
        assertEquals(200, profile.statusCode())
        val statistics = objectMapper.readTree(profile.body()).path("passengerStatistics")
        assertEquals(123, statistics.path("passengers").asInt())
        assertEquals(2025, statistics.path("year").asInt())
        assertEquals(url, statistics.path("sourceUrl").asString())
        jdbc.update("UPDATE airport_detail SET passengers_source = 'wikidata-p3872-2026-12-07' WHERE source_ident = 'TV-SOURCE'")
        val legacy = objectMapper.readTree(get("/api/v1/airports/TV-SOURCE").body()).path("passengerStatistics")
        assertFalse(legacy.hasNonNull("sourceUrl"))
    }

    private fun get(path: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    @TestConfiguration(proxyBeanMethods = false)
    class OfflineWeatherStubConfiguration {
        @Bean
        @Primary
        fun stubAviationWeatherClient(): AviationWeatherClient {
            val builder = RestClient.builder().baseUrl("https://aviationweather.test")
            val server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build()
            server.expect(org.springframework.test.web.client.ExpectedCount.manyTimes(), anything())
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))
            return io.tripventory.geography.infrastructure.weather.NoaaAviationWeatherClient(builder.build())
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_airport_intelligence_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
