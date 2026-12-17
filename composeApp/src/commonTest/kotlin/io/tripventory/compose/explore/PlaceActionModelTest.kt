package io.tripventory.compose.explore

import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.WantEpisode
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.WantMutationEnvelope
import io.tripventory.shared.offline.WantMutationPayload
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaceActionModelTest {
    private val wantDay = LocalDate(2026, 6, 10)

    @Test
    fun fourStatesStayDistinctAndAwardNoTravelPoints() {
        val ghost = placeActionModel(ExploreState(), "p")
        val want = placeActionModel(state(want = true), "p")
        val inked = placeActionModel(state(been = true), "p")
        val again = placeActionModel(state(been = true, want = true), "p")

        assertEquals(InkState.GHOST, ghost.ink)
        assertEquals(WantAction.SET, ghost.wantAction)
        assertFalse(ghost.wantSelected)
        assertEquals(InkState.WANT, want.ink)
        assertEquals(WantControl.WANT, want.wantControl)
        assertEquals(WantAction.CLEAR, want.wantAction)
        assertTrue(want.wantSelected)
        assertEquals(InkState.INKED, inked.ink)
        assertEquals(WantControl.GO_AGAIN, inked.wantControl)
        assertEquals(WantAction.SET, inked.wantAction)
        assertEquals(InkState.GO_AGAIN, again.ink)
        assertEquals(WantAction.CLEAR, again.wantAction)
        assertTrue(listOf(ghost, want, inked, again).all { !it.awardsTravelPoints })
    }

    @Test
    fun historicalImportAfterWantStaysOpenAndDoesNotOfferFulfilment() {
        val state = ExploreState(
            footprintBeenIds = setOf("p1"),
            evidencesByPlace = mapOf("p1" to listOf(day("ev-hist", LocalDate(2024, 5, 1), "p1"))),
            wantEpisodesByPlace = mapOf("p1" to listOf(WantEpisode("w1", "p1", wantedOn = wantDay))),
        )
        val model = placeActionModel(state, "p1")
        assertEquals(InkState.GO_AGAIN, model.ink)
        assertFalse(model.offerFulfilmentLink)
        assertFalse(model.offerUnlink)
        assertFalse(model.awardsTravelPoints)
    }

    @Test
    fun sameDayVisitStaysOpenAndOffersAnExplicitLink() {
        val evidence = day("e1", wantDay)
        val state = ExploreState(
            evidencesByPlace = mapOf("p" to listOf(evidence)),
            wantEpisodesByPlace = mapOf("p" to listOf(WantEpisode("w1", "p", wantedOn = wantDay))),
        )
        val model = placeActionModel(state, "p")
        assertEquals(InkState.GO_AGAIN, model.ink)
        assertTrue(model.offerFulfilmentLink)
        assertEquals(listOf("e1"), model.linkableVisits.map { it.evidenceId })
        assertFalse(model.awardsTravelPoints)
    }

    @Test
    fun repeatVisitFulfilsAndRemovingItReopensTheDream() {
        val later = day("e2", LocalDate(2026, 7, 1))
        val want = WantEpisode("w1", "p", wantedOn = wantDay)
        val visited = ExploreState(
            footprintBeenIds = setOf("p"),
            evidencesByPlace = mapOf("p" to listOf(later)),
            wantEpisodesByPlace = mapOf("p" to listOf(want)),
        )
        assertEquals(InkState.INKED, placeActionModel(visited, "p").ink)
        val removed = visited.copy(
            footprintBeenIds = emptySet(),
            evidencesByPlace = mapOf("p" to listOf(later.copy(active = false))),
        )
        val afterDelete = placeActionModel(removed, "p")
        assertEquals(InkState.WANT, afterDelete.ink)
        assertEquals(WantAction.CLEAR, afterDelete.wantAction)
        assertFalse(afterDelete.awardsTravelPoints)
    }

    @Test
    fun conflictBlocksWantUntilTheOwnerChooses() {
        val payload = Json.encodeToString(
            WantMutationEnvelope.serializer(),
            WantMutationEnvelope(WantMutationPayload("p", "1", WantAction.SET)),
        )
        val conflict = PendingMutation(
            clientMutationId = "11111111-1111-1111-1111-111111111111",
            mutationType = "WANT_MUTATE",
            payloadJson = payload,
            createdAtEpochMillis = 0,
            state = MutationState.CONFLICT,
        )
        val model = placeActionModel(state(want = true), "p", wantConflictIds(listOf(conflict), "p"))
        assertTrue(model.wantBlocked)
        assertEquals(listOf(conflict.clientMutationId), model.conflictIds)
        assertEquals(setOf(conflict.clientMutationId), model.retryableConflictIds)
        assertFalse(model.offerFulfilmentLink)
    }

    @Test
    fun undoConflictCannotBeRetried() {
        val setId = "22222222-2222-2222-2222-222222222222"
        val undoId = "33333333-3333-3333-3333-333333333333"
        val conflicts = listOf(
            conflict("p", setId, WantAction.SET),
            conflict("p", undoId, WantAction.UNDO),
        )
        val refs = wantConflictRefs(conflicts, "p")
        assertEquals(listOf(WantConflictRef(setId, true), WantConflictRef(undoId, false)), refs)
        val model = placeActionModel(
            state(want = true),
            "p",
            refs.map { it.id },
            refs.filter { it.retryable }.map { it.id }.toSet(),
        )
        assertEquals(setOf(setId), model.retryableConflictIds)

    }

    @Test
    fun bulkWantPlansOnlyThePlacesThatChange() {
        val open = setOf("a")
        val applied = bulkWantSteps(listOf("a", "b", "b"), WantAction.SET) { it in open }
        assertEquals(listOf(BulkWantStep("b", WantAction.SET)), applied)
        val cleared = bulkWantSteps(listOf("a", "b"), WantAction.CLEAR) { it in open }
        assertEquals(listOf(BulkWantStep("a", WantAction.CLEAR)), cleared)
        assertTrue(applied.all { it.action == WantAction.SET || it.action == WantAction.CLEAR })
    }

    @Test
    fun closedDreamCanBeRemovedAndAnExplicitLinkCanBeKeptOpen() {
        val evidence = day("ev-same", wantDay)
        val closed = WantEpisode("old", "p", wantedOn = LocalDate(2026, 1, 1), closedOn = LocalDate(2026, 2, 1))
        val linked = WantEpisode("w1", "p", wantedOn = wantDay, explicitFulfilmentEvidenceId = "ev-same")
        val state = ExploreState(
            evidencesByPlace = mapOf("p" to listOf(evidence)),
            wantEpisodesByPlace = mapOf("p" to listOf(closed, linked)),
        )
        val model = placeActionModel(state, "p")
        assertEquals(InkState.INKED, model.ink)
        assertTrue(model.offerUnlink)
        assertEquals(listOf("old"), model.closedEpisodeIds)
    }

    @Test
    fun historyHidesReopenedEpisodesAndPendingDeletions() {
        val history = listOf("open", "deleted", "closed").map {
            io.tripventory.shared.api.WantEpisodeDto(it, "p", "2026-01-01T10:00:00Z", "2026-02-01T10:00:00Z")
        }
        val snapshot = ExploreStoreSnapshot(
            accountNamespace = "test",
            state = ExploreState(wantEpisodesByPlace = mapOf("p" to listOf(WantEpisode("open", "p", wantDay)))),
            pendingHistoryDeletes = setOf("deleted"),
        )
        assertEquals(listOf("closed"), visibleClosedHistory(history, snapshot, "p").map { it.episodeId })
    }

    @Test
    fun historyIncludesProjectedAndAcknowledgedClosuresWithoutDuplicates() {
        val known = io.tripventory.shared.api.WantEpisodeDto("known", "p", "2026-05-01T10:00:00Z", "2026-05-02T10:00:00Z")
        val acknowledged = known.copy(episodeId = "ack")
        val local = WantEpisode("local", "p", LocalDate(2026, 5, 1),
            wantedAtEpochMs = kotlin.time.Instant.parse("2026-05-01T10:00:00Z").toEpochMilliseconds(),
            closedOn = LocalDate(2026, 5, 2),
            closedAtEpochMs = kotlin.time.Instant.parse("2026-05-02T10:00:00Z").toEpochMilliseconds())
        val snapshot = ExploreStoreSnapshot(
            accountNamespace = "test",
            state = ExploreState(wantEpisodesByPlace = mapOf("p" to listOf(local))),
            acknowledgedClosedHistory = listOf(known, acknowledged),
        )
        val visible = visibleClosedHistory(listOf(known), snapshot, "p")
        assertEquals(setOf("known", "ack", "local"), visible.map { it.episodeId }.toSet())
        assertEquals(3, visible.size)
        assertTrue(visible.single { it.episodeId == "local" }.closedTimeUncertain)
    }

    private fun state(been: Boolean = false, want: Boolean = false): ExploreState = ExploreState(
        footprintBeenIds = if (been) setOf("p") else emptySet(),
        wantEpisodesByPlace = if (want) mapOf("p" to listOf(WantEpisode("w", "p", wantedOn = wantDay))) else emptyMap(),
    )

    private fun day(id: String, on: LocalDate, placeId: String = "p") =
        PlaceEvidence(id, placeId, EvidencePrecision.EXACT_DAY, on, on)

    private fun conflict(placeId: String, id: String, action: WantAction) = PendingMutation(
        clientMutationId = id,
        mutationType = "WANT_MUTATE",
        payloadJson = Json.encodeToString(
            WantMutationEnvelope.serializer(),
            WantMutationEnvelope(WantMutationPayload(placeId, "1", action, episodeId = if (action == WantAction.UNDO) "op" else null)),
        ),
        createdAtEpochMillis = 0,
        state = MutationState.CONFLICT,
    )
}
