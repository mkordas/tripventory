package io.tripventory.countryprofile

import tools.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrankfurterFxRateProviderTest {
    private val provider = FrankfurterFxRateProvider(
        jdbc = mock(JdbcTemplate::class.java),
        objectMapper = ObjectMapper(),
        liveFetchEnabled = false,
    )

    @Test
    fun `parses valid Frankfurter v2 JSON rows and rejects malformed entries`() {
        val json = """
            [
              {"base":"EUR","quote":"PLN","date":"2026-12-23","rate":4.275},
              {"base":"USD","quote":"PLN","date":"2026-12-23","rate":3.95},
              {"base":"EUR","quote":"INVALID","date":"2026-12-23","rate":1.2},
              {"base":"EUR","quote":"GBP","date":"2026-12-23","rate":-0.85},
              {"base":"EUR","quote":"JPY","date":"bad-date","rate":162.5}
            ]
        """.trimIndent()
        val parsed = provider.parseFrankfurterV2Response(json, "EUR", Instant.parse("2026-12-24T12:00:00Z"))
        assertEquals(1, parsed.size)
        assertEquals("PLN", parsed.first().quote)
        assertEquals(4.275, parsed.first().rate)
        assertEquals("2026-12-23", parsed.first().date)
    }

    @Test
    fun `same currency returns 1_0 immediately without network`() {
        val resp = provider.getRates("PLN", setOf("pln"), Instant.parse("2026-12-24T12:00:00Z"))
        assertEquals(1, resp.rows.size)
        assertEquals(1.0, resp.rows.first().rate)
        assertEquals("identity", resp.rows.first().provider)
        assertTrue(resp.unavailableQuotes.isEmpty())
    }

    @Test
    fun localSnapshotHasRealCrossRatesAndNeverInventsMissingQuotes() {
        val fx = provider.snapshotRates("BDT", setOf("PLN", "ISK", "XXX"))
        assertEquals(0.033165, fx.rows.single { it.quote == "PLN" }.rate, 1e-10)
        assertEquals(0.033165 / 0.032686, fx.rows.single { it.quote == "ISK" }.rate, 1e-10)
        assertEquals(listOf("XXX"), fx.unavailableQuotes)
    }
}
