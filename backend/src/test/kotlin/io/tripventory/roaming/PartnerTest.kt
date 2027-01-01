package io.tripventory.roaming

import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class PartnerTest {
    @Test fun settlement() {
        val header = "partner,transaction,item,revision,stage,minor,currency"
        val approval = "AIRALO,SYNTH,TEST,1,APPROVED,800,PLN"
        val csv = listOf(header, "AIRALO,SYNTH,TEST,3,REVERSED,300,PLN", approval,
            "AIRALO,SYNTH,TEST,2,PAID,800,PLN", approval).joinToString("\n")
        val result = Revenue.preview(csv).single()
        assertEquals(500L, result.netMinor)
        assertEquals(800L, result.paidMinor)
        assertEquals(-300L, result.outstandingMinor)
        assertThrows(IllegalArgumentException::class.java) { Revenue.preview(csv + "\n" + approval.replace("800", "900")) }
    }

    @Test fun mixedSettlementCurrenciesAreValidationErrors() {
        val csv = "partner,transaction,item,revision,stage,minor,currency\n" +
            "AIRALO,SYNTH,TEST,1,APPROVED,800,PLN\nAIRALO,SYNTH,TEST,2,PAID,800,USD"
        assertThrows(IllegalArgumentException::class.java) { Revenue.preview(csv) }
    }

    @Test fun airalo() {
        val body = """{"meta":{"current_page":1,"last_page":1,"total":1,"per_page":100},
            "data":[{"id":123,"coverage":[{"country_code":"BQ"}],"packages":[{"id":456}]}]}"""
        assertEquals(setOf("BQ"), PartnerCatalogue.airaloPages(1) { body }.single().countryHints)
        assertThrows(IllegalArgumentException::class.java) {
            PartnerCatalogue.airaloPages(1) { body.replace("last_page\":1", "last_page\":2") }
        }
    }

    @Test fun mobiMatter() {
        val data = Json.parseToJsonElement("""[{"productId":"TEST","productCategory":"esim_realtime",
            "sourceAvailable":true,"countries":["NL"]},{"productCategory":"topup"}]""").jsonArray
        assertEquals(setOf("NL"), PartnerCatalogue.mobiProducts(data).single().countryHints)
    }
}
