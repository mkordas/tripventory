package io.tripventory.explore

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.explore.application.ExploreService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.domain.PersonalArchiveValidator
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class ExploreStateIntegrationTest {
    @Autowired private lateinit var explore: ExploreService
    @Autowired private lateinit var snapshots: PlaceSnapshotService
    @Autowired private lateinit var archives: PersonalArchiveService
    @Autowired private lateinit var jdbc: JdbcTemplate
    @LocalServerPort private var port: Int = 0

    @Test
    fun `Want follows occurrence precision and surviving evidence across edits and retries`() {
        val user = user()
        val stranger = user()
        val place = attractions().first()
        val set = command("0", WantAction.SET)
        val first = explore.mutate(user, place, set)
        val wanted = checkNotNull(placeState(user, place).currentIntent)
        val day = Instant.parse(wanted.wantedAt).atOffset(ZoneOffset.UTC).toLocalDate()
        assertEquals(ExplorePlaceStatus.WANT, placeState(user, place).status)
        assertTrue(explore.state(stranger).places.isEmpty())
        assertEquals(0, count("activity", user))

        visit(user, place, day.minusYears(1))
        val sameDay = visit(user, place, day)
        val unknown = visit(user, place, null)
        val strangerVisit = visit(stranger, place, day)
        val unfulfilled = placeState(user, place)
        assertEquals(ExplorePlaceStatus.GO_AGAIN, unfulfilled.status)
        assertEquals(3, unfulfilled.evidenceCount)
        assertEquals(2, unfulfilled.evidence.size)
        assertNull(unfulfilled.fulfilledBy)
        assertThrows(NotFoundException::class.java) {
            explore.mutate(user, place, command(first.intentRevision, WantAction.LINK, evidence = strangerVisit.first))
        }

        val linked = explore.mutate(user, place, command(first.intentRevision, WantAction.LINK, evidence = unknown.first))
        assertEquals(unknown.first.toString(), placeState(user, place).fulfilledBy?.evidenceId)
        deleteVisit(unknown.second, true)
        assertEquals(ExplorePlaceStatus.GO_AGAIN, placeState(user, place).status)
        assertEquals(2, placeState(user, place).evidenceCount)
        deleteVisit(unknown.second, false)
        assertEquals(ExplorePlaceStatus.INKED, placeState(user, place).status)
        val unlinked = explore.mutate(user, place, command(linked.intentRevision, WantAction.UNLINK))

        val dayLater = day.plusDays(3)
        jdbc.update("UPDATE visit_episode SET starts_on = ?, ends_on = ? WHERE id = ?", dayLater, dayLater, sameDay.first)
        assertEquals(sameDay.first.toString(), placeState(user, place).fulfilledBy?.evidenceId)
        // Advance the already-recorded occurrence into the past relative to the next server action.
        jdbc.update("UPDATE place_want_episode SET wanted_at = wanted_at - interval '10 days' WHERE user_id = ?", user)
        jdbc.update("UPDATE visit_episode SET starts_on = ?, ends_on = ? WHERE id = ?", day.minusDays(3), day.minusDays(3), sameDay.first)
        val repeat = explore.mutate(user, place, command(unlinked.intentRevision, WantAction.SET))
        assertEquals(ExplorePlaceStatus.GO_AGAIN, placeState(user, place).status)
        assertEquals(first, explore.mutate(user, place, set))
        assertThrows(ConflictException::class.java) {
            explore.mutate(user, place, command(first.intentRevision, WantAction.CLEAR))
        }

        val revision = explore.state(user).revision
        val page = explore.history(user, revision, 0, 1)
        assertEquals(1, page.entries.size)
        assertEquals(1, page.nextOffset)
        assertNotEquals(page.entries, explore.history(user, revision, 1, 1).entries)
        deleteVisit(sameDay.second, true)
        assertThrows(ConflictException::class.java) { explore.history(user, revision, 1, 1) }

        val closed = explore.mutate(user, place, command(repeat.intentRevision, WantAction.CLEAR))
        val delete = command(closed.intentRevision, WantAction.DELETE_HISTORY, episode = wanted.episodeId)
        val deleted = explore.mutate(user, place, delete)
        assertEquals(deleted, explore.mutate(user, place, delete))
        val archive = archives.exportArchive(user)
        assertEquals(1, archive.wantEpisodes.size)
        assertNotEquals(wanted.episodeId, archive.wantEpisodes.single().episodeId)
        assertTrue(PersonalArchiveValidator.validateJson(archives.exportArchiveJson(user)).valid)
        assertTrue(archives.validateArchiveZip(archives.exportArchiveZip(user)).valid)

        archives.eraseAccount(user)
        for (table in listOf("place_want_episode", "place_want_operation", "place_want_revision")) {
            assertEquals(0, count(table, user))
        }
        assertEquals(1, placeState(stranger, place).evidenceCount)
    }

    @Test
    fun `undo preserves the exact Want episode and rejects later edits`() {
        val user = user()
        val place = attractions().first()
        try {
            val set = command("0", WantAction.SET)
            val first = explore.mutate(user, place, set)
            val original = checkNotNull(placeState(user, place).currentIntent)
            val clear = command(first.intentRevision, WantAction.CLEAR)
            val cleared = explore.mutate(user, place, clear)
            val undo = command(cleared.intentRevision, WantAction.UNDO, episode = clear.operationId)
            val restored = explore.mutate(user, place, undo)
            val current = checkNotNull(placeState(user, place).currentIntent)
            assertEquals(original.episodeId, current.episodeId)
            assertEquals(original.wantedAt, current.wantedAt)
            assertEquals(original.linkedEvidenceId, current.linkedEvidenceId)
            assertEquals(restored, explore.mutate(user, place, undo))
            assertThrows(ConflictException::class.java) {
                explore.mutate(user, place, command(restored.intentRevision, WantAction.UNDO, episode = set.operationId))
            }

            val clearAgain = explore.mutate(user, place, command(restored.intentRevision, WantAction.CLEAR))
            val newSet = command(clearAgain.intentRevision, WantAction.SET)
            val added = explore.mutate(user, place, newSet)
            explore.mutate(user, place, command(added.intentRevision, WantAction.UNDO, episode = newSet.operationId))
            assertNull(placeState(user, place).currentIntent)
            assertEquals(1, count("place_want_episode", user))
            assertEquals(0, count("activity", user))
        } finally {
            archives.eraseAccount(user)
        }
    }

    @Test
    fun `canonical merge keeps one current intent and retires the source for writes`() {
        val user = user()
        val destination = attractions()[1]
        val source = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Explore merge fixture')", source)
        try {
            // A previously visible place disappears from the catalogue once its approved alias is applied.
            val olderEpisode = UUID.randomUUID()
            jdbc.update(
                """INSERT INTO place_want_episode (id, user_id, geo_entity_id, wanted_at)
                   VALUES (?, ?, ?, now() - interval '10 days')""", olderEpisode, user, source,
            )
            jdbc.update("INSERT INTO place_want_revision VALUES (?, ?, 1)", user, source)
            val first = explore.mutate(user, destination, command("0", WantAction.SET))
            jdbc.update("UPDATE geo_entity SET lifecycle_status = 'MERGED', canonical_entity_id = ? WHERE id = ?", destination, source)
            val state = explore.state(user)
            val current = state.places.single()
            assertEquals(destination.toString(), current.geoEntityId)
            assertNotEquals(first.intentRevision, current.intentRevision)
            val past = explore.history(user, state.revision, 0, 20).entries.mapNotNull { it.intent }
                .first { it.episodeId == olderEpisode.toString() }
            assertEquals(current.currentIntent?.wantedAt, past.closedAt)
            assertThrows(NotFoundException::class.java) {
                explore.mutate(user, source, command(current.intentRevision, WantAction.SET))
            }
            val cleared = explore.mutate(user, destination, command(current.intentRevision, WantAction.CLEAR))
            val newerEpisode = checkNotNull(current.currentIntent).episodeId
            explore.mutate(user, destination, command(cleared.intentRevision, WantAction.DELETE_HISTORY, episode = newerEpisode))
            assertNull(placeState(user, destination).currentIntent)
        } finally {
            archives.eraseAccount(user)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", source)
        }
    }

    @Test
    fun `private state responds with a revision ETag and can return 304`() {
        val http = HttpClient.newHttpClient()
        val uri = URI.create("http://127.0.0.1:$port/api/v1/explore/state")
        val response = http.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode(), response.body())
        val etag = response.headers().firstValue("ETag").orElseThrow()
        assertTrue(response.headers().firstValue("Cache-Control").orElseThrow().contains("private"))
        assertTrue(response.headers().firstValue("Cache-Control").orElseThrow().contains("no-store"))
        val cached = http.send(HttpRequest.newBuilder(uri).header("If-None-Match", etag).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(304, cached.statusCode())
        assertNotNull(cached.headers().firstValue("ETag").orElse(null))
    }

    private fun attractions() = snapshots.snapshot().places
        .filter { it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE" }
        .map { it.geoEntityId }

    private fun placeState(user: UUID, place: UUID) =
        explore.state(user).places.single { it.geoEntityId == place.toString() }

    private fun command(revision: String, action: WantAction, evidence: UUID? = null, episode: String? = null) =
        WantMutationDto(UUID.randomUUID().toString(), revision, action, episode, evidence?.toString())

    private fun user(): UUID = UUID.randomUUID().also { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }

    private fun count(table: String, user: UUID): Int =
        checkNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, user))

    private fun visit(user: UUID, place: UUID, date: LocalDate?): Pair<UUID, UUID> {
        val activity = UUID.randomUUID()
        val visit = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, user)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, ?, ?, ?, 'MANUAL_USER')""",
            visit, user, activity, place, if (date == null) "UNKNOWN" else "EXACT_DAY", date, date,
        )
        return visit to activity
    }

    private fun deleteVisit(activity: UUID, deleted: Boolean) {
        val sql = if (deleted) "status = 'SOFT_DELETED', deleted_at = now()" else "status = 'COMPLETED', deleted_at = NULL"
        jdbc.update("UPDATE activity SET $sql WHERE id = ?", activity)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_explore_state_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
