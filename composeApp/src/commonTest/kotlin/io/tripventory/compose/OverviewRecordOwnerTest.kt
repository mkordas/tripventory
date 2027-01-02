package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import io.tripventory.shared.offline.grantOverviewStats
import io.tripventory.shared.offline.persistOwnedOverview
import io.tripventory.shared.offline.OverviewReadIdentity
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverviewRecordOwnerTest {
    @Test
    fun priorSettledDenialCannotBeMistakenForFreshAuthorizedFleet() {
        val complete = AirportInsightsData(
            AirportInsightsLane(null, true),
            AirportInsightsLane(emptyList(), true),
        )
        val denied = complete.copy(fleet = AirportInsightsLane(null, true))
        assertTrue(denied.settled, "A denied lane may legitimately be settled without data")
        kotlin.test.assertFalse(denied.currentFleetReady(true, false, true))
        kotlin.test.assertFalse(complete.currentFleetReady(true, false, false),
            "A fresh timed HTTP response alone is not an authorized pair")
        kotlin.test.assertFalse(complete.currentFleetReady(false, true, false))
        kotlin.test.assertFalse(complete.currentFleetReady(true, true, true))
        kotlin.test.assertFalse(denied.currentFleetReady(true, true, false))
        kotlin.test.assertFalse(complete.copy(rarest = AirportInsightsLane(null, false)).currentFleetReady(true, true, false))
        assertTrue(complete.currentFleetReady(true, true, false), "A known empty authorized fleet is valid")
    }

    @Test
    fun `rendered country action cannot borrow fresh stamp after coalesced denial and regrant`() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "rendered-country")
        val outbox = io.tripventory.shared.offline.OfflineOutbox(settings, "rendered-country")
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        fun progress(code: String) = CountryProgressDto(1, emptyList(),
            listOf(CountryItemDto(geoEntityId = code, name = code, mapKey = code, visited = true)))
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), progress("PL")))
        val rendered = cache.privateReadRevocations.value
        var sends = 0
        val oldAction = { if (countryRecordActionCurrent(cache, rendered) { true }) sends++ }
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), progress("DE")))
        // The retained callback is still owned by the same login, but its source
        // was denied and replaced before Compose had to observe an intermediate frame.
        oldAction()
        assertEquals(0, sends)
        val payload = kotlinx.serialization.json.Json.encodeToString(CountryPreferencesOfflinePayload.serializer(),
            CountryPreferencesOfflinePayload(io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto(listOf("A"))))
        kotlin.test.assertNull(outbox.enqueueCountryPreferencesIfCurrent(payload, 1L) {
            countryRecordActionCurrent(cache, rendered) { true }
        })
        assertTrue(outbox.pending().isEmpty())
        var checks = 0
        kotlin.test.assertNull(outbox.enqueueCountryPreferencesIfCurrent(payload, 1L) { ++checks == 1 })
        assertTrue(outbox.pending().isEmpty())
        val current = cache.privateReadRevocations.value
        if (countryRecordActionCurrent(cache, current) { true }) sends++
        assertEquals(1, sends)
        val queued = kotlin.test.assertNotNull(outbox.enqueueCountryPreferencesIfCurrent(payload, 1L) {
            countryRecordActionCurrent(cache, current) { true }
        })
        assertEquals("COUNTRY_PREFERENCES_UPDATE", queued.mutationType)
        assertEquals(payload, queued.payloadJson)
        assertEquals(listOf(queued), outbox.pending())
    }

    @Test
    fun `old rendered period and era cannot borrow a new broad overview grant`() = runTest {
        val cache = OfflineReadCache(MapSettings(), "rendered-overview")
        val key = "overview_stats_v3_2020"
        val broad = "overview-stats"
        val dto = io.tripventory.shared.api.OverviewStatsDto(year = 2020, flights = 1)
        assertEquals(io.tripventory.shared.offline.store.LocalWriteResult.Stored,
            cache.persistOwnedOverview(cache.beginOverviewRead(OverviewReadIdentity.Stats(AnalyticsPeriod.Year(2020))), dto, { true }) { launch { it() } })
        val old = cache.privateReadRevocations.value
        assertTrue(overviewRecordProjectionCurrent(cache, old, key) { true })
        assertTrue(cache.resolvePrivateRead(broad, cache.beginPrivateRead(broad), false, listOf(key)))
        assertEquals(io.tripventory.shared.offline.OverviewReadGrant.Recovered,
            cache.grantOverviewStats(cache.beginOverviewRead(OverviewReadIdentity.Stats(AnalyticsPeriod.Year(2020))),
                dto.copy(flights = 2)) { true })
        kotlin.test.assertFalse(overviewRecordProjectionCurrent(cache, old, key) { true })
        kotlin.test.assertFalse(overviewRecordProjectionCurrent(cache, old, null) { true })
        assertTrue(overviewRecordProjectionCurrent(cache, cache.privateReadRevocations.value, key) { true })
    }
}
