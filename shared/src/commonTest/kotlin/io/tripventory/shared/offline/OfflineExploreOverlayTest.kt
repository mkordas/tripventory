package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.api.WantUndoContextDto
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.explore.FulfilmentStatus
import io.tripventory.shared.explore.InkState
import kotlinx.datetime.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class InMemorySettings : Settings {
    private val map = linkedMapOf<String, Any>()
    override val keys: Set<String> get() = map.keys.toSet()
    override val size: Int get() = map.size
    override fun clear() { map.clear() }
    override fun remove(key: String) { map.remove(key) }
    override fun hasKey(key: String): Boolean = key in map
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getInt(key: String, defaultValue: Int): Int = map[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String): Int? = map[key] as? Int
    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun getLong(key: String, defaultValue: Long): Long = map[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String): Long? = map[key] as? Long
    override fun putString(key: String, value: String) { map[key] = value }
    override fun getString(key: String, defaultValue: String): String = map[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String): String? = map[key] as? String
    override fun putFloat(key: String, value: Float) { map[key] = value }
    override fun getFloat(key: String, defaultValue: Float): Float = map[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = map[key] as? Float
    override fun putDouble(key: String, value: Double) { map[key] = value }
    override fun getDouble(key: String, defaultValue: Double): Double = map[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = map[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = map[key] as? Boolean
}

class OfflineExploreOverlayTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private var seq = 1

    private fun nextId(): String = "123e4567-e89b-42d3-a456-426614174%03d".format(seq++)

    private fun mutation(
        type: String,
        payloadJson: String,
        state: MutationState = MutationState.PENDING,
        createdAtMs: Long = 1_777_680_000_000L, // 2026-05-02T00:00:00Z
        id: String = nextId(),
    ) = PendingMutation(id, type, payloadJson, null, createdAtMs, state)

    private fun wantMutation(
        placeId: String,
        action: WantAction,
        expectedRev: String = "0",
        clientOccurredAt: String? = "2026-05-02T10:00:00Z",
        episodeId: String? = null,
        evidenceId: String? = null,
        dependsOn: String? = null,
        state: MutationState = MutationState.PENDING,
        id: String = nextId(),
    ): PendingMutation {
        val env = WantMutationEnvelope(
            WantMutationPayload(placeId, expectedRev, action, episodeId, evidenceId, clientOccurredAt, dependsOn)
        )
        return mutation("WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), env), state = state, id = id)
    }

    @Test
    fun `want mutations route to per-entity stream and restore routes to timeline`() {
        assertEquals(MutationStream.entity("p1"), streamOf(wantMutation("p1", WantAction.SET)))
        assertEquals(MutationStream.TIMELINE, streamOf(mutation("WANT_MUTATE", "not json")))
        assertEquals(MutationStream.TIMELINE, streamOf(mutation("ACTIVITY_RESTORE", """{"activityRestore":{"activityId":"a1"}}""")))
    }

    @Test
    fun `offline want marks client clock uncertain and never fabricates fulfilment`() {
        val placeId = "place-1"
        // Even with a client clock skewed far into the past (2020), offline Want stays uncertain.
        val setWant = wantMutation(placeId, WantAction.SET, clientOccurredAt = "2020-01-01T00:00:00Z")
        val visit = mutation("VISIT_CREATE", """{"visit":{"geoEntityId":"$placeId","precision":"EXACT_DAY","startsOn":"2026-05-05"}}""")

        val result = OfflineExploreOverlay.project(serverState = null, outbox = listOf(setWant, visit))
        val proj = result.state.project(placeId)

        assertTrue(proj.isBeen)
        assertTrue(proj.hasOpenWant)
        assertEquals(InkState.GO_AGAIN, proj.inkState)
        val open = assertIs<FulfilmentStatus.Open>(proj.fulfilment)
        assertTrue(open.hasIndeterminateEvidence, "Uncertain client clock must leave fulfilment indeterminate, never fabricated")
        assertTrue(result.state.isStale, "Cold offline overlay without server state is stale")
    }

    @Test
    fun `historical import before synced want leaves want open while later visit fulfils it`() {
        val placeId = "place-hist"
        val server = ExploreStateDto(
            catalogueEdition = "ed-1",
            revision = "rev-1",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.WANT,
                    intentRevision = "1",
                    evidenceCount = 0,
                    evidence = emptyList(),
                    currentIntent = WantEpisodeDto("ep-1", placeId, "2026-05-01T12:00:00Z"),
                )
            ),
        )

        val historicalVisit = mutation("VISIT_CREATE", """{"visit":{"geoEntityId":"$placeId","precision":"EXACT_DAY","startsOn":"2019-06-15"}}""")
        val undatedVisit = mutation("VISIT_CREATE", """{"visit":{"geoEntityId":"$placeId","precision":"UNKNOWN"}}""")
        val afterHistorical = OfflineExploreOverlay.project(server, listOf(historicalVisit, undatedVisit))
        assertEquals(InkState.GO_AGAIN, afterHistorical.state.inkStateOf(placeId))
        assertIs<FulfilmentStatus.Open>(afterHistorical.state.project(placeId).fulfilment)

        val laterVisit = mutation("VISIT_CREATE", """{"visit":{"geoEntityId":"$placeId","precision":"EXACT_DAY","startsOn":"2026-05-10"}}""")
        val afterLater = OfflineExploreOverlay.project(server, listOf(historicalVisit, laterVisit))
        assertEquals(InkState.INKED, afterLater.state.inkStateOf(placeId))
        assertIs<FulfilmentStatus.Fulfilled>(afterLater.state.project(placeId).fulfilment)
    }

    @Test
    fun `deleting one of two visits keeps Been and restoring the last visit brings Been back`() {
        val placeId = "place-two"
        val server = ExploreStateDto(
            catalogueEdition = "ed-1",
            revision = "rev-1",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.INKED,
                    intentRevision = "0",
                    evidenceCount = 2,
                    evidence = listOf(
                        ExploreEvidenceDto(placeId, "v1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2024-04-01", "2024-04-01"),
                        ExploreEvidenceDto(placeId, "v2", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2025-07-02", "2025-07-02"),
                    ),
                )
            ),
        )
        val activityMap = mapOf("act-1" to setOf("v1"), "act-2" to setOf("v2"))

        val deleteFirst = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"act-1"}}""")
        val afterOneDelete = OfflineExploreOverlay.project(server, listOf(deleteFirst), knownActivityToEvidence = activityMap)
        val projOne = afterOneDelete.state.project(placeId)
        assertTrue(projOne.isBeen)
        assertEquals(1, projOne.activeEvidenceCount)
        assertEquals(InkState.INKED, projOne.inkState)
        assertFalse(afterOneDelete.state.isPartial)

        val deleteSecond = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"act-2"}}""")
        val afterBothDeleted = OfflineExploreOverlay.project(server, listOf(deleteFirst, deleteSecond), knownActivityToEvidence = activityMap)
        assertFalse(afterBothDeleted.state.project(placeId).isBeen)
        assertEquals(InkState.GHOST, afterBothDeleted.state.inkStateOf(placeId))

        val restoreSecond = mutation("ACTIVITY_RESTORE", """{"activityRestore":{"activityId":"act-2"}}""")
        val afterRestore = OfflineExploreOverlay.project(server, listOf(deleteFirst, deleteSecond, restoreSecond), knownActivityToEvidence = activityMap)
        assertTrue(afterRestore.state.project(placeId).isBeen)
        assertEquals(1, afterRestore.state.project(placeId).activeEvidenceCount)
    }

    @Test
    fun `deleting both representative visits when server has a third marks Been uncertain instead of dropping it`() {
        val placeId = "place-three"
        val server = ExploreStateDto(
            catalogueEdition = "ed-1",
            revision = "rev-1",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.INKED,
                    intentRevision = "0",
                    evidenceCount = 3,
                    evidence = listOf(
                        ExploreEvidenceDto(placeId, "v1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2023-01-01", "2023-01-01"),
                        ExploreEvidenceDto(placeId, "v2", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2024-01-01", "2024-01-01"),
                    ),
                )
            ),
        )
        val del1 = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"v1"}}""")
        val del2 = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"v2"}}""")
        val result = OfflineExploreOverlay.project(server, listOf(del1, del2))

        assertTrue(result.state.isPartial)
        assertTrue(placeId in result.uncertainPlaces)
        val proj = result.state.project(placeId)
        assertTrue(proj.isBeen, "Surviving unrepresented third visit must preserve Been")
        assertTrue(proj.isBeenUncertain)
    }

    @Test
    fun `visit update and trip stops recompute fulfilment without inheriting trip dates for undated stops`() {
        val placeId = "place-edit"
        val stopPlaceId = "place-stop"
        val server = ExploreStateDto(
            catalogueEdition = "ed-1",
            revision = "rev-1",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.GO_AGAIN,
                    intentRevision = "1",
                    evidenceCount = 1,
                    evidence = listOf(
                        ExploreEvidenceDto(placeId, "v1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2025-01-01", "2025-01-01")
                    ),
                    currentIntent = WantEpisodeDto("ep-1", placeId, "2026-05-01T00:00:00Z"),
                ),
                ExplorePlaceStateDto(
                    geoEntityId = stopPlaceId,
                    status = ExplorePlaceStatus.WANT,
                    intentRevision = "1",
                    evidenceCount = 0,
                    evidence = emptyList(),
                    currentIntent = WantEpisodeDto("ep-2", stopPlaceId, "2026-05-01T00:00:00Z"),
                ),
            ),
        )
        val updateVisit = mutation(
            "VISIT_UPDATE",
            """{"visitUpdate":{"visitId":"v1","geoEntityId":"$placeId","rowVersion":1,"precision":"EXACT_DAY","startsOn":"2026-05-10","endsOn":"2026-05-10"}}"""
        )
        val tripStop = mutation(
            "TRIP_HISTORICAL_UPSERT",
            """{"tripHistoricalUpsert":{"startsOn":"2026-05-15","cityStops":[{"geoEntityId":"$stopPlaceId","transit":false},{"geoEntityId":"transit-only","transit":true}]}}"""
        )

        val result = OfflineExploreOverlay.project(server, listOf(updateVisit, tripStop))
        assertEquals(InkState.INKED, result.state.inkStateOf(placeId), "Updated visit after Want should fulfil it")
        assertEquals(InkState.GO_AGAIN, result.state.inkStateOf(stopPlaceId), "Undated stop must not inherit trip dates to fabricate fulfilment")
        assertEquals(InkState.GHOST, result.state.inkStateOf("transit-only"), "Transit stop must not mark Been")
    }

    @Test
    fun `pending unverified mapped trip stop cannot ink a city or attraction`() {
        val mapped = mutation("TRIP_HISTORICAL_UPSERT",
            """{"tripHistoricalUpsert":{"cityStops":[{"geoEntityId":"town","visitTargetId":"attraction"},{"geoEntityId":"town-only","visitTargetId":"town-only"}]}}""")
        val result = OfflineExploreOverlay.project(null, listOf(mapped))
        assertEquals(InkState.GHOST, result.state.inkStateOf("town"))
        assertEquals(InkState.GHOST, result.state.inkStateOf("attraction"))
        assertEquals(InkState.INKED, result.state.inkStateOf("town-only"))
        assertEquals(setOf("town", "attraction"), result.uncertainPlaces)
    }

    @Test
    fun `conflicted want stream is held back while other places continue projecting`() {
        val conflicted = wantMutation("place-a", WantAction.CLEAR, expectedRev = "0", state = MutationState.CONFLICT)
        val healthy = wantMutation("place-b", WantAction.SET, expectedRev = "0", state = MutationState.PENDING)

        val result = OfflineExploreOverlay.project(serverState = null, outbox = listOf(conflicted, healthy))
        assertEquals(1, result.heldBack)
        assertEquals(1, result.appliedPending)
        assertEquals(1, result.conflicts.size)
        assertEquals(InkState.GHOST, result.state.inkStateOf("place-a"))
        assertEquals(InkState.WANT, result.state.inkStateOf("place-b"))
    }

    @Test
    fun `chained offline want mutations advance expectedIntentRevision and sync in one pass`() = runTest {
        val outbox = OfflineOutbox(InMemorySettings(), namespace = "acct-1")
        val op1Id = nextId()
        val op2Id = nextId()
        val env1 = WantMutationEnvelope(WantMutationPayload("p1", "0", WantAction.SET, clientOccurredAt = "2026-05-02T10:00:00Z"))
        val env2 = WantMutationEnvelope(
            WantMutationPayload("p1", "pending:$op1Id", WantAction.CLEAR, clientOccurredAt = "2026-05-02T10:01:00Z", dependsOnMutationId = op1Id)
        )
        outbox.enqueue("WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), env1), 1000L, clientMutationId = op1Id)
        outbox.enqueue("WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), env2), 1001L, clientMutationId = op2Id)

        val receivedRevisions = mutableListOf<String>()
        val engine = OfflineSyncEngine(outbox) { item ->
            val payload = json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation
            receivedRevisions += payload.expectedIntentRevision
            if (item.clientMutationId == op1Id) {
                outbox.advanceChainedWantRevision(op1Id, "rev-1")
            }
            MutationSendResult.Applied
        }

        val summary = engine.syncOnce()
        assertEquals(2, summary.applied)
        assertEquals(0, summary.conflicts)
        assertEquals(0, summary.remaining)
        assertEquals(listOf("0", "rev-1"), receivedRevisions)
    }

    @Test
    fun `undo after a synced set reopens the server episode and does not add the pending snapshot`() {
        val placeId = "p1"
        val server = ExploreStateDto(
            catalogueEdition = "ed",
            revision = "rev-2",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.WANT,
                    intentRevision = "2",
                    evidenceCount = 0,
                    evidence = emptyList(),
                    currentIntent = WantEpisodeDto("real-id", placeId, "2026-05-02T10:00:00Z"),
                ),
            ),
        )
        val clearId = nextId()
        val clear = wantMutation(placeId, WantAction.CLEAR, expectedRev = "2", clientOccurredAt = "2026-05-02T10:01:00Z", id = clearId)
        val undo = mutation(
            "WANT_MUTATE",
            json.encodeToString(
                WantMutationEnvelope.serializer(),
                WantMutationEnvelope(
                    WantMutationPayload(
                        placeId,
                        "pending:$clearId",
                        WantAction.UNDO,
                        episodeId = clearId,
                        clientOccurredAt = "2026-05-02T10:02:00Z",
                        dependsOnMutationId = clearId,
                    ),
                ),
            ),
            id = nextId(),
        )

        val episodes = OfflineExploreOverlay.project(server, listOf(clear, undo)).state.wantEpisodesByPlace.getValue(placeId)

        assertEquals(listOf("real-id"), episodes.map { it.episodeId })
        assertTrue(episodes.single().isOpen)
    }

    @Test
    fun `undo of a bulk set over a fulfilled dream leaves only that dream open`() {
        val placeId = "p1"
        val server = ExploreStateDto(
            catalogueEdition = "ed",
            revision = "rev-1",
            places = listOf(
                ExplorePlaceStateDto(
                    geoEntityId = placeId,
                    status = ExplorePlaceStatus.GO_AGAIN,
                    intentRevision = "1",
                    evidenceCount = 1,
                    evidence = listOf(
                        ExploreEvidenceDto(placeId, "visit-1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2026-06-01", "2026-06-01"),
                    ),
                    currentIntent = WantEpisodeDto("E1", placeId, "2026-05-01T00:00:00Z"),
                ),
            ),
        )
        val setId = nextId()
        val set = wantMutation(placeId, WantAction.SET, expectedRev = "1", clientOccurredAt = "2026-06-02T10:00:00Z", id = setId)
        val undo = mutation(
            "WANT_MUTATE",
            json.encodeToString(
                WantMutationEnvelope.serializer(),
                WantMutationEnvelope(
                    WantMutationPayload(
                        placeId,
                        "pending:$setId",
                        WantAction.UNDO,
                        episodeId = setId,
                        clientOccurredAt = "2026-06-02T10:05:00Z",
                        dependsOnMutationId = setId,
                    ),
                ),
            ),
            id = nextId(),
        )

        val episodes = OfflineExploreOverlay.project(server, listOf(set, undo)).state.wantEpisodesByPlace.getValue(placeId)
        val open = episodes.filter { it.isOpen }

        assertEquals(listOf("E1"), open.map { it.episodeId })
        assertTrue(episodes.none { it.episodeId == "pending:$setId" })
    }

    @Test
    fun `synced clear undo restores canonical history even if it is absent from the current-state feed`() {
        val place = "p1"
        val previous = WantEpisodeDto("canonical-id", place, "2026-04-30T10:00:00Z",
            linkedEvidenceId = "visit-id", wantedTimeUncertain = true)
        val server = ExploreStateDto("ed", "server-clear", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.GHOST, "clear-rev", 0, emptyList()),
        ))
        val command = WantMutationPayload(place, "clear-rev", WantAction.UNDO, episodeId = nextId(),
            undoContext = WantUndoContextDto(previous = previous))
        val queued = mutation("WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), WantMutationEnvelope(command)))
        val restored = OfflineExploreOverlay.project(server, listOf(queued)).state.wantEpisodesByPlace.getValue(place).single()
        assertTrue(restored.isOpen)
        assertEquals("canonical-id", restored.episodeId)
        assertEquals(LocalDate(2026, 4, 30), restored.wantedOn)
        assertEquals("visit-id", restored.explicitFulfilmentEvidenceId)
        assertTrue(restored.wantedAtUncertain)
    }

    @Test
    fun `newer authoritative Want survives a stale undo and stale pending predecessor`() {
        val place = "p1"
        val newer = WantEpisodeDto("newer-id", place, "2026-06-02T10:00:00Z")
        val server = ExploreStateDto("ed", "server-newer", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "newer-rev", 0, emptyList(), newer),
        ))
        val clear = wantMutation(place, WantAction.CLEAR, expectedRev = "old-rev")
        val old = WantEpisodeDto("old-id", place, "2026-04-30T10:00:00Z")
        val stale = WantMutationPayload(place, "old-rev", WantAction.UNDO, episodeId = nextId(),
            undoContext = WantUndoContextDto(previous = old))
        val chained = WantMutationPayload(place, "pending:${clear.clientMutationId}", WantAction.UNDO,
            episodeId = clear.clientMutationId, dependsOnMutationId = clear.clientMutationId)
        for (command in listOf(stale, chained)) {
            val undo = mutation("WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), WantMutationEnvelope(command)))
            val queue = if (command.dependsOnMutationId != null) listOf(clear, undo) else listOf(undo)
            val projected = OfflineExploreOverlay.project(server, queue)
            assertEquals("newer-id", projected.state.wantEpisodesByPlace.getValue(place).single().episodeId)
            assertTrue(place in projected.uncertainPlaces)
        }
    }

    @Test
    fun `acknowledgement binds a queued or racing undo to the canonical receipt`() = runTest {
        val outbox = OfflineOutbox(InMemorySettings(), namespace = "ack")
        val originalId = nextId()
        val previous = WantEpisodeDto("canonical-id", "p1", "2026-05-02T10:00:00Z")
        val context = WantUndoContextDto(previous = previous)
        fun undoPayload() = json.encodeToString(WantMutationEnvelope.serializer(), WantMutationEnvelope(
            WantMutationPayload("p1", "pending:$originalId", WantAction.UNDO,
                episodeId = originalId, dependsOnMutationId = originalId),
        ))
        outbox.enqueue("WANT_MUTATE", undoPayload(), 1L)
        outbox.advanceChainedWantRevision(originalId, "ack-rev", context)
        outbox.enqueue("WANT_MUTATE", undoPayload(), 2L)
        for (item in outbox.pending()) {
            val decoded = json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation
            assertEquals("ack-rev", decoded.expectedIntentRevision)
            assertEquals(null, decoded.dependsOnMutationId)
            assertEquals(context, decoded.undoContext)
        }
    }

    @Test
    fun `discard rejected original also removes only its dependent undo`() = runTest {
        val outbox = OfflineOutbox(InMemorySettings(), "discard-undo")
        val originalId = nextId()
        val undoId = nextId()
        val independentId = nextId()
        val original = wantMutation("p", WantAction.SET, id = originalId)
        val undo = wantMutation("p", WantAction.UNDO, expectedRev = "pending:$originalId",
            episodeId = originalId, dependsOn = originalId, id = undoId)
        val independent = wantMutation("q", WantAction.SET, id = independentId)
        outbox.enqueueBatch(listOf(original, undo, independent))
        outbox.markConflict(originalId, "stale")
        outbox.discard(originalId)
        assertEquals(listOf(independentId), outbox.pending().map { it.clientMutationId })
    }

    @Test
    fun `batch with blocked stream is rejected before any durable write`() = runTest {
        val outbox = OfflineOutbox(InMemorySettings(), "atomic-batch")
        val rejected = wantMutation("p", WantAction.SET)
        outbox.enqueueBatch(listOf(rejected))
        outbox.markConflict(rejected.clientMutationId, "stale")
        val before = outbox.pending()
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            outbox.enqueueBatch(listOf(wantMutation("q", WantAction.SET), wantMutation("p", WantAction.CLEAR)))
        }
        assertEquals(before, outbox.pending())
    }

    @Test
    fun `durable acknowledgement advances dependent undo before process termination`() = runTest {
        val settings = InMemorySettings()
        val outbox = OfflineOutbox(settings, "durable")
        val set = wantMutation("p", WantAction.SET)
        val undo = wantMutation("p", WantAction.UNDO, expectedRev = "pending:${set.clientMutationId}",
            episodeId = set.clientMutationId, dependsOn = set.clientMutationId)
        outbox.enqueueBatch(listOf(set, undo))
        val created = WantEpisodeDto("server-id", "p", "2026-05-02T10:00:00Z")
        outbox.advanceChainedWantRevision(set.clientMutationId, "ack", WantUndoContextDto(createdEpisodeId = created.episodeId),
            WantAppliedIntentDto("p", created))
        // Simulate process death before syncOnce's remove callback.
        val restarted = OfflineOutbox(settings, "durable")
        assertEquals(listOf(undo.clientMutationId), restarted.pending().map { it.clientMutationId })
        assertEquals(created, restarted.acknowledgedWantChanges().single().result.appliedIntent?.currentIntent)
        val command = json.decodeFromString(WantMutationEnvelope.serializer(), restarted.pending().single().payloadJson).wantMutation
        assertEquals("ack", command.expectedIntentRevision)
        assertEquals("server-id", command.undoContext?.createdEpisodeId)
        restarted.remove(set.clientMutationId)
        assertEquals(1, restarted.acknowledgedWantChanges().size)
        restarted.confirmWantRefresh(setOf(set.clientMutationId))
        assertTrue(OfflineOutbox(settings, "durable").acknowledgedWantChanges().isEmpty())
    }

    @Test
    fun `edition mismatch marks overlay stale`() {
        val server = ExploreStateDto("edition-server-2", "rev-2", emptyList())
        val result = OfflineExploreOverlay.project(server, emptyList(), expectedCatalogueEdition = "edition-local-1")
        assertTrue(result.editionMismatch)
        assertTrue(result.state.isStale)
    }

    @Test
    fun `full history merges repeat visits and closed want episodes when revision matches`() {
        val placeId = "place-hist"
        val ev1 = ExploreEvidenceDto(placeId, "ev-1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2020-01-10", "2020-01-10")
        val ev2 = ExploreEvidenceDto(placeId, "ev-2", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2022-02-10", "2022-02-10")
        val ev3 = ExploreEvidenceDto(placeId, "ev-3", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2024-03-10", "2024-03-10")
        val closedEp = WantEpisodeDto("ep-closed", placeId, "2022-01-01T00:00:00Z", closedAt = "2023-01-01T00:00:00Z")
        val server = ExploreStateDto(
            "ed-1", "rev-1",
            listOf(ExplorePlaceStateDto(placeId, ExplorePlaceStatus.INKED, "1", 3, listOf(ev1, ev2), currentIntent = null)),
        )
        val matchingHistory = io.tripventory.shared.api.ExploreHistoryDto(
            "ed-1", "rev-1",
            listOf(
                io.tripventory.shared.api.ExploreHistoryEntryDto(evidence = ev3),
                io.tripventory.shared.api.ExploreHistoryEntryDto(intent = closedEp),
            ),
        )
        val merged = OfflineExploreOverlay.project(server, emptyList(), fullHistory = matchingHistory)
        assertEquals(3, merged.state.evidencesByPlace[placeId]?.size)
        assertEquals(listOf("ep-closed"), merged.state.wantEpisodesByPlace[placeId]?.map { it.episodeId })
        assertFalse(merged.state.isPartial)

        // Mismatched revision must be ignored so stale history never leaks over newer server state.
        val staleHistory = matchingHistory.copy(revision = "rev-0")
        val ignored = OfflineExploreOverlay.project(server, emptyList(), fullHistory = staleHistory)
        assertEquals(2, ignored.state.evidencesByPlace[placeId]?.size)
        assertTrue(ignored.state.wantEpisodesByPlace[placeId].isNullOrEmpty())

        // Pending DELETE_HISTORY removes closed episode from merged history.
        val del = wantMutation(placeId, WantAction.DELETE_HISTORY, expectedRev = "1", episodeId = "ep-closed")
        val afterDelete = OfflineExploreOverlay.project(server, listOf(del), fullHistory = matchingHistory)
        assertTrue(afterDelete.state.wantEpisodesByPlace[placeId].isNullOrEmpty())
    }
}
