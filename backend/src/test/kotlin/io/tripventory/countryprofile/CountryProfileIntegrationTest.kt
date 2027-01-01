package io.tripventory.countryprofile

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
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
class CountryProfileIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    @Autowired private lateinit var mapper: ObjectMapper
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM user_saved_itineraries WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM user_saved_countries WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM user_country_checklist_state WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM user_traveller_settings WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM fx_reference_rates_cache")
    }

    private fun call(method: String, path: String, body: String? = null, language: String = "en"): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .header("Accept-Language", language)
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `resolves ISL JP and NORTHERN_CYPRUS profiles and returns 404 for unknown`() {
        val islResp = call("GET", "/api/v1/countries/ISL/profile")
        assertEquals(200, islResp.statusCode(), islResp.body())
        val isl = mapper.readTree(islResp.body())
        assertEquals("ISL", isl.path("mapKey").asString())
        assertEquals("SAFE_TO_DRINK", isl.path("essentials").path("tapWater").path("verdict").asString())
        assertTrue(isl.path("score").path("total").asDouble() > 9.0)

        val jpResp = call("GET", "/api/v1/countries/JP/profile")
        assertEquals(200, jpResp.statusCode(), jpResp.body())
        assertEquals("JPN", mapper.readTree(jpResp.body()).path("mapKey").asString())
        assertEquals("LEFT", mapper.readTree(jpResp.body()).path("essentials").path("driving").path("side").asString())

        val ncResp = call("GET", "/api/v1/countries/NORTHERN_CYPRUS/profile")
        assertEquals(200, ncResp.statusCode(), ncResp.body())
        assertEquals("NORTHERN_CYPRUS", mapper.readTree(ncResp.body()).path("mapKey").asString())

        val unknownResp = call("GET", "/api/v1/countries/NONEXISTENT_XYZ/profile")
        assertEquals(404, unknownResp.statusCode())
    }

    @Test
    fun `legacy device defaults require explicit confirmation and local FX is offline`() {
        val legacy = """{"plugTypes":["C","E"],"voltageCapability":"DUAL_VOLTAGE_100_240","supports50Hz":true,"supports60Hz":true}"""
        val endpoint = "/api/v1/settings/traveller"
        for (confirmed in listOf(false, true)) {
            val body = """{"referenceCurrency":"BDT","deviceConfirmed":$confirmed,"plugProfile":$legacy}"""
            assertEquals(200, call("PUT", endpoint, body).statusCode())
            // The API omits default-valued fields. Validate the decoded client contract.
            val stored = mapper.readValue(call("GET", endpoint).body(),
                io.tripventory.shared.countryprofile.TravellerSettingsDto::class.java)
            assertEquals("BDT", stored.referenceCurrency)
            assertEquals(confirmed, stored.deviceConfirmed)
            assertEquals(if (confirmed) "DUAL_VOLTAGE_100_240" else "UNKNOWN",
                stored.plugProfile.voltageCapability.name)
            assertEquals(if (confirmed) listOf("C", "E") else emptyList<String>(), stored.plugProfile.plugTypes)
        }
        val rates = call("GET", "/api/v1/countries/fx/rates?base=BDT&quotes=PLN")
        assertEquals(200, rates.statusCode())
        assertTrue(rates.body().contains("NBP"))
    }

    @Test
    fun `passport selection changes only latest settings and never evicts a saved passport`() {
        val settings = "/api/v1/settings/traveller"
        val passport = "$settings/passport"
        fun stored() = mapper.readValue(call("GET", settings).body(),
            io.tripventory.shared.countryprofile.TravellerSettingsDto::class.java)
        // The first explicit passport does not accidentally discard migrated currency.
        assertEquals(200, call("PUT", passport, """{"passport":"DE","legacyCurrency":"EUR"}""").statusCode())
        assertEquals("EUR", stored().referenceCurrency)
        assertEquals(listOf("DE"), stored().passportNationalities)

        // A different preferences screen has written newer unrelated fields.
        assertEquals(200, call("PUT", settings,
            """{"referenceCurrency":"BDT","homeCountryKey":"POL","explicitCurrencyChosen":true,"droneOperator":true,"passportNationalities":["PL","DE","FR","IT","ES"]}""").statusCode())
        assertEquals(200, call("PUT", passport, """{"passport":"DE","legacyCurrency":"EUR"}""").statusCode())
        val latest = stored()
        assertEquals("BDT", latest.referenceCurrency)
        assertEquals("POL", latest.homeCountryKey)
        assertTrue(latest.droneOperator && latest.explicitCurrencyChosen)
        assertEquals(listOf("DE","PL","FR","IT","ES"), latest.passportNationalities)

        assertEquals(409, call("PUT", passport, """{"passport":"GB"}""").statusCode())
        assertEquals(latest, stored())
        jdbc.update("UPDATE user_traveller_settings SET settings_json = ? WHERE user_id = ?", "{", demoUser)
        assertEquals(409, call("PUT", passport, """{"passport":"PL"}""").statusCode())
        assertEquals("{", jdbc.queryForObject("SELECT settings_json FROM user_traveller_settings WHERE user_id = ?", String::class.java, demoUser))
    }

    @Test
    fun `traveller settings checklist save and per-user reset work cleanly while keeping shared FX cache`() {
        // Seed shared FX cache row (must survive /__test/reset)
        jdbc.update(
            "INSERT INTO fx_reference_rates_cache(base_currency, quote_currency, rate, publication_date, provider) VALUES ('EUR', 'PLN', 4.28, '2026-12-23', 'test-seed')"
        )

        val putSettings = call(
            "PUT",
            "/api/v1/settings/traveller",
            """{"homeCountryKey":"POL","referenceCurrency":"EUR","explicitCurrencyChosen":true,"passportNationalities":["PL"]}""",
        )
        assertEquals(200, putSettings.statusCode(), putSettings.body())
        val getSettings = mapper.readTree(call("GET", "/api/v1/settings/traveller").body())
        assertEquals("EUR", getSettings.path("referenceCurrency").asString())
        assertEquals("POL", getSettings.path("homeCountryKey").asString())

        val saveResp = call("PUT", "/api/v1/countries/ISL/save", """{"saved":true}""")
        assertEquals(200, saveResp.statusCode())
        assertTrue(mapper.readTree(call("GET", "/api/v1/countries/ISL/profile").body()).path("saved").asBoolean())

        val checkResp = call("PUT", "/api/v1/countries/ISL/checklist/entry-docs", """{"completed":true}""")
        assertEquals(204, checkResp.statusCode())

        val resetResp = call("POST", "/__test/reset")
        assertEquals(204, resetResp.statusCode())

        assertFalse(mapper.readTree(call("GET", "/api/v1/countries/ISL/profile").body()).path("saved").asBoolean())
        val afterReset = mapper.readTree(call("GET", "/api/v1/settings/traveller").body())
        assertTrue(!afterReset.has("homeCountryKey") || afterReset.path("homeCountryKey").isNull)
        assertTrue(!afterReset.has("referenceCurrency") || afterReset.path("referenceCurrency").asString() == "PLN")
        val cachedFxCount = jdbc.queryForObject("SELECT COUNT(*) FROM fx_reference_rates_cache", Int::class.java)
        assertEquals(1, cachedFxCount)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
