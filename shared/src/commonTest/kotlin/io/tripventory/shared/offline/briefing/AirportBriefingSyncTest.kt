package io.tripventory.shared.offline.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.AirportKnowledgeBatchItemDto
import io.tripventory.shared.api.AirportKnowledgeBatchResponseDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirportBriefingSyncTest {
    private class FakeStore(var allowSave: Boolean = true) : AirportBriefingLocalStore {
        val data = mutableMapOf<Pair<String, String>, CachedBriefingEntry>()
        val clearedAccounts = mutableListOf<String>()

        override suspend fun load(iata: String, language: String) = data[iata.uppercase() to language]

        override suspend fun save(entry: CachedBriefingEntry): Boolean {
            if (!allowSave) return false
            data[entry.iata.uppercase() to entry.language] = entry
            return true
        }

        override suspend fun clearPrivateState(accountNamespace: String) {
            clearedAccounts.add(accountNamespace)
        }
    }

    private class FakeRemote(
        private val responder: (List<String>, String) -> AirportKnowledgeBatchResponseDto,
    ) : AirportBriefingRemoteSource {
        var callCount = 0
        val requestedBatches = mutableListOf<List<String>>()

        override suspend fun fetchBatch(
            iataCodes: List<String>,
            language: String,
            includeDetails: Boolean,
            knownVersion: String?,
        ): AirportKnowledgeBatchResponseDto {
            callCount++
            requestedBatches.add(iataCodes)
            return responder(iataCodes, language)
        }
    }

    @Test
    fun twentyFlightsWithRepeatedAirportsMakeSingleBatchCallAndSurviveOfflineRestart() = runTest {
        val store = FakeStore()
        val remote = FakeRemote { codes, _ ->
            AirportKnowledgeBatchResponseDto(
                catalogueVersion = "v1-test",
                items = codes.map { c ->
                    AirportKnowledgeBatchItemDto(
                        iata = c,
                        status = "OK",
                        knowledge = AirportKnowledgeDto(
                            airportId = "id-$c",
                            catalogueVersion = "v1-test",
                            briefing = AirportBriefingDto(airportId = "id-$c", iata = c),
                        ),
                    )
                },
            )
        }
        val sync = AirportBriefingSync(store, remote)
        val flights20 = List(20) { i -> listOf("MXP", "KRK", "ALC", "WAW")[i % 4] }
        val loaded = sync.loadBatchLocalFirst(flights20, "pl")
        assertEquals(1, remote.callCount)
        assertEquals(4, remote.requestedBatches.single().size)
        assertEquals(setOf("MXP", "KRK", "ALC", "WAW"), loaded.keys)

        // Simulate offline restart with new sync instance reusing persisted store: 0 network calls.
        val offlineRemote = FakeRemote { _, _ -> throw RuntimeException("offline") }
        val restarted = AirportBriefingSync(store, offlineRemote)
        val reloaded = restarted.loadBatchLocalFirst(flights20, "pl")
        assertEquals(0, offlineRemote.callCount)
        assertEquals(4, reloaded.size)
    }

    @Test
    fun corruptSaveAndEmptyOverwritePreserveLastKnownGoodCache() = runTest {
        val store = FakeStore()
        val mxpBriefing = AirportKnowledgeDto(
            airportId = "mxp-id",
            catalogueVersion = "v1-good",
            briefing = AirportBriefingDto(airportId = "mxp-id", iata = "MXP"),
        )
        store.save(CachedBriefingEntry("MXP", "mxp-id", "v1-good", "en", mxpBriefing))
        val remote = FakeRemote { _, _ ->
            AirportKnowledgeBatchResponseDto(
                items = listOf(AirportKnowledgeBatchItemDto("MXP", "OK", AirportKnowledgeDto(facts = emptyList())))
            )
        }
        val sync = AirportBriefingSync(store, remote)
        val res = sync.loadBatchLocalFirst(listOf("MXP"), "en")
        assertEquals("v1-good", res["MXP"]?.catalogueVersion)
        assertEquals("MXP", res["MXP"]?.briefing?.iata)
    }

    @Test
    fun staleResponseGuardRejectsPreviousLocaleAndOutboxIsIdempotentAndClearedOnLogout() = runTest {
        val store = FakeStore()
        val sync = AirportBriefingSync(store, FakeRemote { _, _ -> AirportKnowledgeBatchResponseDto() })
        val reqKey = BriefingViewKey("acc-1", "seg-1", "en", "t1", 1)
        val activeKey = BriefingViewKey("acc-1", "seg-1", "pl", "t1", 2)
        assertFalse(sync.shouldApplyResponse(reqKey, activeKey))
        assertTrue(sync.shouldApplyResponse(activeKey, activeKey))

        val mut = BriefingMutation.BaggageReport(
            "mut-1",
            BaggageCheckReportRequestDto("KRK", "FR", "2027-01-01", "FR1"),
        )
        sync.enqueue(mut)
        sync.enqueue(mut)
        assertEquals(1, sync.pendingCount())
        assertEquals(1, sync.flushOutbox { true })
        assertEquals(0, sync.pendingCount())
        sync.enqueue(mut) // Already completed — ignored.
        assertEquals(0, sync.pendingCount())

        sync.onLogout("acc-1")
        assertEquals(listOf("acc-1"), store.clearedAccounts)
    }
}
