package io.tripventory.compose.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.WifiNetworkDto
import io.tripventory.shared.api.WifiOwnerPinnedDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AirportCommunityProjectionTest {
    @Test
    fun matchingPhysicalAirportAndPublishedCohortsOnly() {
        val scope = AirportBriefingDto(airportId = "airport-a", iata = "TST",
            wifiNetworks = listOf(WifiNetworkDto("known", ssid = "Fixture"), WifiNetworkDto("pinned", networkLabel = "Owner network")))
        val valid = BaggageCheckAggregateDto("TST", "XX", 90, uniquePersons = 5, publishable = true)
        val wifi = WifiQualityAggregateDto("TST", "known", 90, uniquePersons = 5, publishable = true, medianDownloadMbps = 10.0)
        val pinned = WifiQualityAggregateDto("TST", "pinned", 90, publishable = false,
            ownerPinnedReport = WifiOwnerPinnedDto("2027-01-01", false, false, downloadMbps = 20.0))
        val response = AirportKnowledgeDto(
            airportId = "airport-a", briefing = scope,
            baggageAggregates = listOf(valid, valid.copy(operatingAirline = "YY", uniquePersons = 4), valid.copy(airportIata = "BAD")),
            wifiAggregates = listOf(wifi, wifi.copy(networkId = "unknown"), wifi.copy(airportIata = "BAD"), pinned),
        )
        val safe = airportCommunityForIdentity(response, "airport-a", "TST")
        assertEquals(listOf(valid), safe.baggage)
        assertEquals(listOf("Fixture" to wifi, "Owner network" to pinned), safe.wifi)
        assertFalse(airportCommunityForIdentity(response, "airport-b", "TST").hasContent)
        assertFalse(airportCommunityForIdentity(response.copy(baggageAggregates = emptyList(),
            wifiAggregates = listOf(wifi.copy(publishable = false), pinned.copy(ownerPinnedReport = pinned.ownerPinnedReport?.copy(measurementExpired = true)))),
            "airport-a", "TST").hasContent)
    }
}
