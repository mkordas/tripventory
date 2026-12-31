package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportSearchIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineAirportProfileTest {
    private val airport = AirportSnapshotEntryDto(
        geoEntityId = "airport-1", iataCode = "KRK", icaoCode = "EPKK", name = "Test Airport",
        cityName = "Kraków", countryName = "Poland", timeZoneId = "Europe/Warsaw",
        latitude = 50.0, longitude = 19.0, lifecycleStatus = "ACTIVE",
        annualPassengers = 1234L, passengersYear = 2025
    )

    @Test
    fun frozenCrownEditionRetainsAllFourteenCodesWithoutGuessingAirportIdentity() {
        val edition = loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata }
        assertEquals(setOf("BRR", "CVU", "DCY", "GIB", "HGL", "IXL", "LDH", "LUA", "LZY", "MAU", "SAB", "SBH", "SVJ", "TEX"), edition)
        val sab = airport.copy(iataCode = "SAB", geoEntityId = "00000000-0000-4000-8000-000000000301", icaoCode = null)
        val duplicate = sab.copy(geoEntityId = "00000000-0000-4000-8000-000000000302", lifecycleStatus = "CLOSED")
        val resolution = io.tripventory.shared.offline.airports.AirportWorldSets.resolveCrownJewels(listOf(sab), edition)
        assertEquals("SAB", resolution.member("SAB", sab.geoEntityId)?.iataCode)
        assertNull(resolution.member("SAB", duplicate.geoEntityId))
        assertEquals(14, resolution.editionSize)
        val ambiguous = io.tripventory.shared.offline.airports.AirportWorldSets.resolveCrownJewels(listOf(sab, duplicate), edition)
        assertNull(ambiguous.member("SAB", sab.geoEntityId))
        assertNull(ambiguous.member("SAB", duplicate.geoEntityId))
        assertEquals(14, ambiguous.editionSize)
    }

    @Test
    fun transportFailureClearsOnHttpResponseEvenWhenTheServerReturnsAnError() = runTest {
        var connected = false
        val client = HttpClient(MockEngine {
            if (!connected) throw IOException("offline")
            respond("", HttpStatusCode.ServiceUnavailable)
        }) { observeConnectivity() }
        try {
            assertFailsWith<IOException> { client.get("https://api.example.test/") }
            assertTrue(OfflineMode.unreachable.value)
            connected = true
            client.get("https://api.example.test/")
            assertFalse(OfflineMode.unreachable.value)
        } finally {
            client.close()
            OfflineMode.unreachable.value = false
        }
    }

    @Test
    fun disconnectedSearchOpensAnUnseenAirportWithoutCallingTheServer() = runTest {
        val index = AirportSearchIndex(listOf(airport))
        for (term in listOf("EPKK", "krakow", "KRK")) {
            val item = searchAirportDirectory(true, { error("Unexpected request") }) { index.search(term) }!!.single()
            val profile = item.localProfile(airport)
            assertEquals("airport-1", profile.airport.geoEntityId)
            assertEquals("KRK", profile.airport.lookupIdentifier)
            assertEquals("Europe/Warsaw", profile.airport.timeZoneId)
            assertEquals(50.0, profile.airport.latitude)
            assertEquals(1234L, profile.passengerStatistics?.passengers)
            assertEquals(2025, profile.passengerStatistics?.year)
            assertNull(profile.weather)
            assertNull(profile.flightBoard)
        }
    }

    @Test
    fun missingYearOrReassignedCodeDoesNotProducePassengerFigures() {
        val item = airport.directoryItem()
        assertNull(item.localProfile(airport.copy(passengersYear = null)).passengerStatistics)
        assertNull(item.localProfile(airport.copy(geoEntityId = "airport-2")).passengerStatistics)
    }

    @Test
    fun retryableFailureUsesCatalogueButAnOnlineEmptyResultRemainsEmpty() = runTest {
        val fallback = searchAirportDirectory(false, { throw ApiCallException(503, "") }) { listOf(airport) }
        assertEquals(airport.directoryItem(), fallback?.single())
        assertTrue(searchAirportDirectory(false, { emptyList() }) { error("Unexpected fallback") }!!.isEmpty())
        assertNull(searchAirportDirectory(true, { error("Unexpected request") }) { null })
    }

    @Test
    fun cancellationAndAuthorizationFailureNeverUseFallback() = runTest {
        assertFailsWith<CancellationException> {
            searchAirportDirectory(false, { throw CancellationException() }) { listOf(airport) }
        }
        assertFailsWith<ApiCallException> {
            searchAirportDirectory(false, { throw ApiCallException(403, "") }) { listOf(airport) }
        }
    }

    @Test
    fun authoritativeDenialMatchesOnly401And403() {
        assertTrue(isAuthoritativeDenial(ApiCallException(401, "")))
        assertTrue(isAuthoritativeDenial(ApiCallException(403, "")))
        for (status in listOf(400, 404, 408, 422, 429, 500, 503)) {
            assertFalse(isAuthoritativeDenial(ApiCallException(status, "")), "status=$status")
        }
        assertFalse(isAuthoritativeDenial(null))
        assertFalse(isAuthoritativeDenial(IOException("offline")))
        assertFalse(isAuthoritativeDenial(kotlinx.serialization.SerializationException("corrupt")))
        assertFalse(isAuthoritativeDenial(IllegalStateException("bad")))
        assertFalse(isAuthoritativeDenial(UnsupportedOperationException("unsupported")))
    }
}
