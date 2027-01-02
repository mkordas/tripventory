package io.tripventory.deals

import io.tripventory.deals.infrastructure.readHints
import io.tripventory.deals.infrastructure.verification
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import kotlin.test.*

class ApiShTest {
    @Test fun noInferredDiscountOrUnavailableFare() {
        val scans = verification("KTW","FNC",LocalDate.parse("2027-01-26"),true)
        val data = Json.parseToJsonElement("""{"from":{"code":"KTW"},"to":{"code":"FNC"},
            "passengers":{"adults":1},"price_type":"wdc","days":[{"date":"2027-01-26",
            "price":{"amount":204.28,"currency":"PLN"},"original_price":{"amount":999},
            "flights":1,"city_group_airport":false}]}""").jsonObject
        assertTrue(scans.first().readHints(data).isEmpty())
        val fare = scans.last().readHints(data).single()
        assertTrue(fare.club)
        assertEquals(20428L, fare.minor)
        val fr = verification("KRK","GDN", LocalDate.parse("2027-02-01"),false).single()
        val sold = Json.parseToJsonElement("""{"from":"KRK","to":"GDN","currency":"PLN",
            "days":[{"date":"2027-02-01","price":66,"sold_out":true,"unavailable":false}]}""").jsonObject
        assertTrue(fr.readHints(sold).isEmpty())
    }
}

class DealRetryTest {
    @Test fun respectsProviderDelay() {
        assertEquals(7203L,io.tripventory.deals.infrastructure.retryDelaySeconds(429,7200,3))
        assertEquals(910L,io.tripventory.deals.infrastructure.retryDelaySeconds(503,null,10))
        assertEquals(1800L,io.tripventory.deals.infrastructure.retryDelaySeconds(0,null,0))
    }
}

class DiscoveryContractTest {
    private val scan = Scan("test","google-flights/v1/deals",mapOf("from" to "KRK"))
    private fun hints(fields: String) = scan.readHints(Json.parseToJsonElement(
        """{"deals":[{"destination":"ABC","price":1200,"currency":"PLN",$fields}]}"""
    ).jsonObject)

    @Test fun missingCollectionIsSchemaChange() {
        assertFailsWith<io.tripventory.deals.infrastructure.SchemaChanged> {
            scan.readHints(Json.parseToJsonElement("""{"offers":[]}""").jsonObject)
        }
        assertTrue(scan.readHints(Json.parseToJsonElement("""{"deals":[{"destination":"ATH","price":20}]}""").jsonObject).isEmpty())
    }

    @Test fun wrongDirection() {
        assertTrue(hints(""""origin":"CMB"""").isEmpty())
    }

    @Test fun departureUsesLocalDay() {
        assertEquals(LocalDate.parse("2027-08-19"),
            hints(""""departure":"2027-08-18T23:00:00Z"""").single().departure)
    }
}
