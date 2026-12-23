package io.tripventory.geography.api

import io.tripventory.common.ApiExceptionHandler
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportKnowledgeReader
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import org.junit.jupiter.api.Test
import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.http.MediaType
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertEquals

/**
 * `GET /api/v1/airports/{iata}/knowledge` over MockMvc (standalone, no Spring context). The reader is a
 * deterministic fake, so each contract case is isolated from the catalogue and the database.
 */
class AirportKnowledgeControllerTest {
    private val today = LocalDate.of(2026, 12, 20)
    private val clock = Clock.fixed(today.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)

    private val changi = listOf(
        AirportFactDto("PAY_PER_USE_LOUNGE", "YES", listOf("https://www.changiairport.com/en/at-changi/facilities-and-services-directory/shower-and-spa-services.html"), "2026-12-20", false),
        AirportFactDto("CITY_RAIL_LINK", "YES", listOf("https://www.changiairport.com/en/at-changi/transport-and-directions/leaving-the-airport.html"), "2026-12-20", false),
    )

    private class FakeReader(
        private val facts: Map<String, List<AirportFactDto>> = emptyMap(),
        private val failure: Throwable? = null,
    ) : AirportKnowledgeReader {
        val calls = mutableListOf<Pair<String, LocalDate>>()
        val languages = mutableListOf<String>()

        override fun knowledge(identifier: String, today: LocalDate, languageTag: String): AirportKnowledgeDto {
            calls += identifier to today
            languages += languageTag
            failure?.let { throw it }
            // Stub of AirportCatalogService.requireByIataCode: trims and upper-cases, then rejects non-IATA input.
            val iata = identifier.trim().uppercase()
            if (!iata.matches(Regex("[A-Z0-9]{3}"))) throw IllegalArgumentException("Airport code must be a three-character IATA code")
            if (iata == "ZZZ") throw NotFoundException("Airport ZZZ was not found in the Tripventory catalogue")
            return AirportKnowledgeDto(facts[iata].orEmpty())
        }
    }

    /**
     * Spring's own converter, built from a [JsonMapper.Builder] the way the application's converter is: that constructor
     * registers the ProblemDetail mixin, which flattens the problem properties to the top level (what clients read).
     * Non-null inclusion mirrors `spring.jackson.default-property-inclusion: non_null` in application.yml.
     */
    private val converter = JacksonJsonHttpMessageConverter(
        JsonMapper.builder().changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_NULL) },
    )

    private fun mvc(reader: AirportKnowledgeReader): MockMvc =
        MockMvcBuilders.standaloneSetup(AirportKnowledgeController(reader, clock))
            .setControllerAdvice(ApiExceptionHandler())
            .setMessageConverters(converter)
            .build()

    @Test
    fun `a known airport returns its facts with source, date and freshness`() {
        val reader = FakeReader(mapOf("SIN" to changi))
        mvc(reader).get("/api/v1/airports/SIN/knowledge") { accept = MediaType.APPLICATION_JSON }
            .andExpect {
                status { isOk() }
                jsonPath("$.facts.length()") { value(2) }
                jsonPath("$.facts[0].code") { value("PAY_PER_USE_LOUNGE") }
                jsonPath("$.facts[0].value") { value("YES") }
                jsonPath("$.facts[0].verifiedOn") { value("2026-12-20") }
                jsonPath("$.facts[0].stale") { value(false) }
                jsonPath("$.facts[0].sourceUrls[0]") { value(changi[0].sourceUrls.single()) }
            }
    }

    @Test
    fun `the request language is forwarded to the knowledge reader`() {
        val reader = FakeReader()
        mvc(reader).get("/api/v1/airports/SIN/knowledge") { header("Accept-Language", "pl-PL") }
            .andExpect { status { isOk() } }
        assertEquals(listOf("pl-PL"), reader.languages)
    }

    @Test
    fun `missing Accept-Language header defaults to empty string`() {
        val reader = FakeReader()
        mvc(reader).get("/api/v1/airports/SIN/knowledge")
            .andExpect { status { isOk() } }
        assertEquals(listOf(""), reader.languages)
    }

    @Test
    fun `the request date comes from the injected clock`() {
        val reader = FakeReader(mapOf("SIN" to changi))
        mvc(reader).get("/api/v1/airports/SIN/knowledge")
        assertEquals(listOf("SIN" to today), reader.calls)
    }

    @Test
    fun `an airport with no recorded rows is a 200 with an empty facts array`() {
        mvc(FakeReader()).get("/api/v1/airports/KRK/knowledge") { accept = MediaType.APPLICATION_JSON }
            .andExpect {
                status { isOk() }
                content { string("{\"facts\":[]}") }
            }
    }

    @Test
    fun `a stale fact keeps its source and date but has a null value`() {
        val stale = AirportFactDto("OPEN_24H", null, listOf("https://www.example.gov/airport"), "2024-12-19", true)
        mvc(FakeReader(mapOf("KRK" to listOf(stale)))).get("/api/v1/airports/KRK/knowledge")
            .andExpect {
                status { isOk() }
                jsonPath("$.facts[0].value") { doesNotExist() }
                jsonPath("$.facts[0].stale") { value(true) }
                jsonPath("$.facts[0].verifiedOn") { value("2024-12-19") }
            }
    }

    @Test
    fun `an unknown IATA code is 404 with the shared problem envelope`() {
        mvc(FakeReader()).get("/api/v1/airports/ZZZ/knowledge") { accept = MediaType.APPLICATION_JSON }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("not_found") }
                jsonPath("$.status") { value(404) }
                jsonPath("$.properties") { doesNotExist() }
            }
    }

    @Test
    fun `a malformed airport code is a 400, not a server error`() {
        mvc(FakeReader()).get("/api/v1/airports/1/knowledge")
            .andExpect { status { isBadRequest() } }
    }

    @Test
    fun `a broken shipped catalogue is a 500 with the generic envelope, never a 400`() {
        val broken = IllegalStateException("Airport Knowledge catalogue is invalid: anchors.tsv line 2: bad IATA code")
        mvc(FakeReader(failure = broken)).get("/api/v1/airports/SIN/knowledge") { accept = MediaType.APPLICATION_JSON }
            .andExpect {
                status { isInternalServerError() }
                jsonPath("$.code") { value("unexpected") }
                jsonPath("$.status") { value(500) }
                jsonPath("$.properties") { doesNotExist() }
            }
    }
}
