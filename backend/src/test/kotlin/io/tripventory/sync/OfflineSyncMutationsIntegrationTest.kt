package io.tripventory.sync

import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.common.ConflictException
import io.tripventory.explore.application.ExploreService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.WantAction
import io.tripventory.sync.application.SyncActivityRestorePayload
import io.tripventory.sync.application.SyncActivitySoftDeletePayload
import io.tripventory.sync.application.SyncCollectionMemberPayload
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.sync.application.SyncTripCityStop
import io.tripventory.sync.application.SyncTripUpsertPayload
import io.tripventory.sync.application.SyncVisitPayload
import io.tripventory.sync.application.SyncVisitUpdatePayload
import io.tripventory.sync.application.SyncWantMutationPayload
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.autovisit.auto-enabled=true"]
)
@ActiveProfiles("local")
class OfflineSyncMutationsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var trips: io.tripventory.roadtrips.application.RoadTripService
    @Autowired private lateinit var sync: SyncMutationService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var explore: ExploreService
    @Autowired private lateinit var snapshots: PlaceSnapshotService
    @Autowired private lateinit var visits: io.tripventory.visits.application.VisitEpisodeService
    @Autowired private lateinit var timeline: io.tripventory.visits.application.VisitTimelineService
    @Autowired private lateinit var autoVisits: io.tripventory.visits.application.AutoVisitCommitService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444462")
    private val otherUserId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444463")

    @BeforeEach
    fun reset() {
        for (uid in listOf(userId, otherUserId)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
            jdbc.update("DELETE FROM place_want_operation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM place_want_revision WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM place_want_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)", uid)
            jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", uid)
        }
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun cmd(type: String, build: SyncMutationCommand.() -> SyncMutationCommand) =
        SyncMutationCommand(UUID.randomUUID(), type).build()

    @Test
    fun `direct manual visit and offline replay share the same receipt and do not duplicate or update the episode`() {
        val place = entity("ATTRACTION", "Synthetic receipt test")
        val date = LocalDate.of(2025, 5, 1)
        val mutationId = UUID.randomUUID()
        val principal = object : io.tripventory.identity.CurrentUserProvider {
            override fun requireUserId(): UUID = userId
        }
        val controller = io.tripventory.visits.api.VisitController(visits, timeline, principal, autoVisits, sync)
        val request = io.tripventory.visits.api.CreateVisitRequest(place, VisitDatePrecision.EXACT_DAY, date, date)
        val first = controller.create(request, "en", mutationId)
        val replay = sync.apply(userId, SyncMutationCommand(mutationId, "VISIT_CREATE",
            visit = SyncVisitPayload(place, VisitDatePrecision.EXACT_DAY, date, date)))
        assertEquals(first.id.toString(), replay["id"].asString())
        assertEquals(first, controller.create(request, "en", mutationId))
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.ConflictException::class.java) {
            controller.create(request.copy(notes = "changed"), "en", mutationId)
        }
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.ConflictException::class.java) {
            sync.apply(userId, SyncMutationCommand(mutationId, "VISIT_CREATE",
                visit = SyncVisitPayload(place, VisitDatePrecision.EXACT_DAY, date.plusDays(1), date.plusDays(1))))
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?", Int::class.java, userId, place))
        assertEquals(0L, jdbc.queryForObject("SELECT row_version FROM visit_episode WHERE id = ?", Long::class.java, first.id))
    }

    @Test
    fun `visit update then soft delete keep the activity row and are idempotent`() {
        val place = entity("ATTRACTION", "Sync tower")
        val created = sync.apply(userId, cmd("VISIT_CREATE") {
            copy(visit = SyncVisitPayload(place, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 1)))
        })
        val visitId = UUID.fromString(created["id"].asString())
        val activityId = UUID.fromString(created["activityId"].asString())

        val update = cmd("VISIT_UPDATE") {
            copy(visitUpdate = SyncVisitUpdatePayload(visitId, place, 0, VisitDatePrecision.YEAR, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)))
        }
        sync.apply(userId, update)
        sync.apply(userId, update) // retry returns the first response; the row version is bumped only once
        assertEquals("YEAR", jdbc.queryForObject("SELECT date_precision FROM visit_episode WHERE id = ?", String::class.java, visitId))
        assertEquals(1L, jdbc.queryForObject("SELECT row_version FROM visit_episode WHERE id = ?", Long::class.java, visitId))

        val delete = cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(activityId)) }
        sync.apply(userId, delete)
        sync.apply(userId, cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(activityId)) })
        assertEquals("SOFT_DELETED", jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, activityId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE id = ?", Int::class.java, visitId), "child rows are preserved (OD-08)")
    }

    @Test
    fun `soft delete of a foreign activity changes nothing`() {
        val other = UUID.randomUUID()
        val response = sync.apply(userId, cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(other)) })
        assertEquals(false, response["deleted"].asBoolean())
    }

    @Test
    fun `collection member toggle has set semantics`() {
        val place = entity("CITY", "Setville")
        val collection = collections.create(userId, "Offline list", null)
        fun toggle(member: Boolean) = sync.apply(userId, cmd("COLLECTION_MEMBER_TOGGLE") {
            copy(collectionMember = SyncCollectionMemberPayload(collection.id, place, member))
        })
        toggle(true); toggle(true)
        assertEquals(1, collections.members(userId, collection.id).size)
        toggle(false); toggle(false) // removing an already absent member must not fail the queue
        assertTrue(collections.members(userId, collection.id).isEmpty())
    }

    @Test
    fun `lost online creation response and later offline autosaves produce a single trip`() {
        val city = entity("CITY", "Sample City")
        val queued = cmd("TRIP_HISTORICAL_UPSERT") {
            copy(tripHistoricalUpsert = SyncTripUpsertPayload(title = "Latest", cityStops = listOf(SyncTripCityStop(city))))
        }
        val direct = trips.createHistorical(
            userId, "First", null, null,
            listOf(io.tripventory.roadtrips.application.HistoricalCityStopInput(city, null, null, null, false)),
            null, io.tripventory.shared.domain.TravelMode.CAR, creationId = queued.clientMutationId
        )
        val result = sync.apply(userId, queued)
        assertEquals(direct.id.toString(), result["id"].asString())
        assertEquals(result, sync.apply(userId, queued))
        assertEquals("Latest", trips.get(userId, direct.id).title)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `historical trip upsert creates then replaces the same trip`() {
        val city = entity("CITY", "Tripton")
        val created = sync.apply(userId, cmd("TRIP_HISTORICAL_UPSERT") {
            copy(tripHistoricalUpsert = SyncTripUpsertPayload(
                title = "Offline trip", startsOn = LocalDate.of(2025, 6, 1), endsOn = LocalDate.of(2025, 6, 2),
                cityStops = listOf(SyncTripCityStop(city))
            ))
        })
        val tripId = UUID.fromString(created["id"].asString())
        val update = cmd("TRIP_HISTORICAL_UPSERT") {
            copy(tripHistoricalUpsert = SyncTripUpsertPayload(
                tripId = tripId, expectedRowVersion = 0L, title = "Renamed", startsOn = LocalDate.of(2025, 6, 1), endsOn = LocalDate.of(2025, 6, 3),
                cityStops = listOf(SyncTripCityStop(city))
            ))
        }
        val updated = sync.apply(userId, update)
        assertEquals(updated, sync.apply(userId, update))
        assertEquals(updated, sync.apply(userId, update.copy(clientMutationId = UUID.randomUUID())))
        val stale = update.copy(
            clientMutationId = UUID.randomUUID(),
            tripHistoricalUpsert = requireNotNull(update.tripHistoricalUpsert).copy(title = "Different")
        )
        assertThrows(ConflictException::class.java) { sync.apply(userId, stale) }
        assertEquals(1L, trips.get(userId, tripId).rowVersion)
        assertEquals(tripId.toString(), updated["id"].asString())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `want sync enforces revision, idempotent retry, uncertain client clock, stale clear, and account isolation`() {
        val place = snapshots.snapshot().places.first { it.entityType == "ATTRACTION" }.geoEntityId
        val op1 = cmd("WANT_MUTATE") {
            copy(wantMutation = SyncWantMutationPayload(place, "0", WantAction.SET, clientOccurredAt = "2020-01-01T00:00:00Z"))
        }
        val first = sync.apply(userId, op1)
        val rev1 = first["intentRevision"].asString()
        val createdId = first["undoContext"]["createdEpisodeId"].asString()

        // Duplicate retry with identical payload returns the exact same revision without duplicating episodes.
        assertEquals(rev1, sync.apply(userId, op1)["intentRevision"].asString())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM place_want_episode WHERE user_id = ? AND geo_entity_id = ?", Int::class.java, userId, place))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, userId), "Want never writes an activity")

        // Uncertain client clock is recorded on the episode and never leaks to another user.
        val stateA = explore.state(userId).places.single { it.geoEntityId == place.toString() }
        assertEquals(ExplorePlaceStatus.WANT, stateA.status)
        val original = checkNotNull(stateA.currentIntent)
        assertTrue(original.wantedTimeUncertain)
        assertEquals(original.episodeId, createdId)
        assertEquals(original.episodeId, first["appliedIntent"]["currentIntent"]["episodeId"].asString())
        assertTrue(explore.state(otherUserId).places.isEmpty(), "No cross-user Want leak")

        // Reusing the same clientMutationId with a different Want payload throws 409 Conflict.
        assertThrows(ConflictException::class.java) {
            sync.apply(userId, op1.copy(wantMutation = SyncWantMutationPayload(place, "0", WantAction.CLEAR)))
        }

        // Device B advances: CLEAR (rev1 -> rev2) then SET (rev2 -> rev3).
        val clearOp = cmd("WANT_MUTATE") {
            copy(wantMutation = SyncWantMutationPayload(place, rev1, WantAction.CLEAR))
        }
        val cleared = sync.apply(userId, clearOp)
        val rev2 = cleared["intentRevision"].asString()
        val previous = cleared["undoContext"]["previous"]
        assertEquals(original.episodeId, previous["episodeId"].asString())
        assertEquals(original.wantedAt, previous["wantedAt"].asString())
        assertEquals(place.toString(), cleared["appliedIntent"]["geoEntityId"].asString())
        assertTrue(cleared["appliedIntent"]["currentIntent"]?.isNull != false)
        assertEquals(original.episodeId, cleared["closedIntent"]["episodeId"].asString())
        assertEquals(original.wantedAt, cleared["closedIntent"]["wantedAt"].asString())
        assertTrue(cleared["closedIntent"]["closedAt"].asString().isNotBlank())
        assertEquals(original.wantedAt, sync.apply(userId, clearOp)["undoContext"]["previous"]["wantedAt"].asString())
        val durable = jdbc.queryForObject(
            "SELECT response_body::text FROM sync_mutation WHERE user_id = ? AND client_mutation_id = ?",
            String::class.java, userId, clearOp.clientMutationId,
        ).orEmpty()
        assertTrue(!durable.contains("undoContext") && !durable.contains("wantedAt"), "Undo dates must not be copied into receipts")
        val rev3 = sync.apply(userId, cmd("WANT_MUTATE") {
            copy(wantMutation = SyncWantMutationPayload(place, rev2, WantAction.SET))
        })["intentRevision"].asString()

        // Device A sends a stale CLEAR against rev1 -> rejected with 409; Device B's open Want survives.
        assertThrows(ConflictException::class.java) {
            sync.apply(userId, cmd("WANT_MUTATE") {
                copy(wantMutation = SyncWantMutationPayload(place, rev1, WantAction.CLEAR))
            })
        }
        val afterStale = explore.state(userId).places.single { it.geoEntityId == place.toString() }
        assertEquals(ExplorePlaceStatus.WANT, afterStale.status)
        assertEquals(rev3, afterStale.intentRevision)
        val oldReceipt = sync.apply(userId, clearOp)
        assertEquals(rev2, oldReceipt["intentRevision"].asString())
        assertTrue(oldReceipt["undoContext"]?.isNull != false, "A stale receipt must not offer an undo projection")
    }

    @Test
    fun `activity soft delete followed by restore via sync restores the visit`() {
        val place = entity("ATTRACTION", "Restorable tower")
        val created = sync.apply(userId, cmd("VISIT_CREATE") {
            copy(visit = SyncVisitPayload(place, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 8, 1), LocalDate.of(2025, 8, 1)))
        })
        val activityId = UUID.fromString(created["activityId"].asString())

        sync.apply(userId, cmd("ACTIVITY_SOFT_DELETE") { copy(activitySoftDelete = SyncActivitySoftDeletePayload(activityId)) })
        assertEquals("SOFT_DELETED", jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, activityId))

        val restored = sync.apply(userId, cmd("ACTIVITY_RESTORE") { copy(activityRestore = SyncActivityRestorePayload(activityId)) })
        assertEquals(activityId.toString(), restored["activityId"].asString())
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, activityId))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_sync_offline_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
