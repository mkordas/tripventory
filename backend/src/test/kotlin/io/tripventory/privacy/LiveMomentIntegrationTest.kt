package io.tripventory.privacy

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.privacy.domain.LiveMomentRecordResult
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.SuppressionReason
import io.tripventory.sync.application.SyncActivitySoftDeletePayload
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.UpdateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** TV-1061: PostGIS integration tests for live_moment, suppression counts, outbox, retraction, Undo and erasure. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class LiveMomentIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var recorder: LiveMomentRecorder
    @Autowired private lateinit var circles: SharingCircleService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var trash: ActivityTrashService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var flightCorrections: FlightCorrectionService
    @Autowired private lateinit var flightExtras: FlightExtrasService
    @Autowired private lateinit var sync: SyncMutationService
    @Autowired private lateinit var archive: PersonalArchiveService

    private val http: HttpClient = HttpClient.newHttpClient()
    private val user: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUser: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @BeforeEach
    fun reset() {
        for (uid in listOf(user, otherUser)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
            jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", uid)
            jdbc.update("DELETE FROM live_moment WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE user_id = ?)", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
    }

    private fun grantAllConsents(owner: UUID = user) {
        val circleId = UUID.fromString(circles.createCircle(owner, "Family").id)
        LiveConsentKind.entries.forEach { circles.grantConsent(owner, circleId, it, null) }
        // Fixture events deliberately precede the test clock; establish their consent window.
        jdbc.update("UPDATE circle_consent SET granted_at = ? WHERE circle_id = ?",
            Timestamp.from(Instant.now().minusSeconds(300)), circleId)
    }

    private fun anyEntity(type: String): UUID = requireNotNull(
        jdbc.queryForObject(
            "SELECT id FROM geo_entity WHERE entity_type = ? AND lifecycle_status = 'ACTIVE' ORDER BY canonical_name LIMIT 1",
            UUID::class.java,
            type,
        ),
    )

    private fun anyAttractionOrCity(): UUID = jdbc.query(
        "SELECT id FROM geo_entity WHERE entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE' ORDER BY canonical_name LIMIT 1",
        { rs, _ -> rs.getObject(1, UUID::class.java) },
    ).firstOrNull() ?: anyEntity("CITY")

    private fun recordInTx(event: LiveMomentRecordEvent): LiveMomentRecordResult =
        requireNotNull(transactions.execute { recorder.record(event) })

    private fun deleteMomentHttp(id: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/live/moments/$id"))
            .timeout(Duration.ofSeconds(10))
            .DELETE()
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `schema matches contract and has no coordinate address or flight-number columns`() {
        val columns = jdbc.query(
            """SELECT table_name, column_name, data_type, udt_name
                 FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name IN ('live_moment', 'live_moment_suppression', 'live_moment_outbox')
                ORDER BY table_name, ordinal_position""".trimIndent(),
        ) { rs, _ ->
            Triple(
                rs.getString("table_name"),
                rs.getString("column_name"),
                rs.getString("udt_name").lowercase(),
            )
        }

        val byTable = columns.groupBy({ it.first }, { it.second })
        assertEquals(
            listOf(
                "id", "user_id", "kind", "origin", "place_entity_id", "source_ref",
                "occurred_at", "observed_at", "processed_at", "visible_at",
                "local_date", "zone_id", "dedup_key", "payload", "revision", "deleted_at",
            ),
            byTable["live_moment"],
        )
        assertEquals(
            listOf("user_id", "day", "kind", "reason", "count"),
            byTable["live_moment_suppression"],
        )
        assertEquals(
            listOf("id", "moment_id", "created_at", "due_at", "drained_at"),
            byTable["live_moment_outbox"],
        )

        val forbiddenColumnTokens = listOf(
            "lat", "lon", "lng", "coord", "geom", "point", "gps", "location",
            "address", "street", "postal", "zip",
            "flight_number", "flight_no", "carrier", "airline", "pnr", "booking", "registration",
        )
        val forbiddenTypes = setOf("geometry", "geography", "point")
        for ((table, col, udt) in columns) {
            val lower = col.lowercase()
            assertTrue(
                forbiddenColumnTokens.none { lower.contains(it) },
                "Forbidden column $table.$col violates Live Moments privacy contract",
            )
            assertFalse(udt in forbiddenTypes, "Forbidden spatial type $udt on $table.$col")
        }

        // Database CHECK constraint also rejects every non-live origin even on direct SQL writes.
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        for (origin in LiveOrigin.entries.filterNot { it.isLive }) {
            assertThrows(DataIntegrityViolationException::class.java) {
                jdbc.update(
                    """INSERT INTO live_moment (
                           id, user_id, kind, origin, source_ref, occurred_at, observed_at,
                           processed_at, visible_at, local_date, zone_id, dedup_key
                       ) VALUES (?, ?, 'AT_ATTRACTION', ?, 'raw-ref', ?, ?, ?, ?, ?, 'UTC', ?)""".trimIndent(),
                    UUID.randomUUID(), user, origin.name,
                    Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now.plusSeconds(45)),
                    LocalDate.now(ZoneOffset.UTC), "RAW:${origin.name}",
                )
            }
        }
    }

    @Test
    fun `two concurrent writers with the same dedup key store exactly one moment and one outbox row`() {
        grantAllConsents()
        val place = anyAttractionOrCity()
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val workers = 6
        val barrier = CyclicBarrier(workers)
        val pool = Executors.newFixedThreadPool(workers)

        try {
            val futures = (1..workers).map { idx ->
                pool.submit<LiveMomentRecordResult> {
                    barrier.await(15, TimeUnit.SECONDS)
                    recordInTx(
                        LiveMomentRecordEvent(
                            userId = user,
                            kind = LiveMomentKind.AT_ATTRACTION,
                            origin = LiveOrigin.LIVE_HERE_NOW,
                            placeEntityId = place,
                            sourceRef = "visit-concurrent-$idx",
                            occurredAt = now.minusSeconds(15),
                            observedAt = now.minusSeconds(5),
                            processedAt = now,
                            confidence = LiveConfidence.USER_CONFIRMED,
                            localDate = today,
                            zoneId = ZoneId.of("UTC"),
                        ),
                    )
                }
            }
            val results = futures.map { it.get(30, TimeUnit.SECONDS) }
            val recorded = results.filterIsInstance<LiveMomentRecordResult.Recorded>()
            val suppressed = results.filterIsInstance<LiveMomentRecordResult.Suppressed>()

            assertEquals(1, recorded.size, "Exactly one concurrent writer may win: $results")
            assertEquals(workers - 1, suppressed.size)
            assertTrue(suppressed.all { it.reason == SuppressionReason.DUPLICATE })

            val dedupKey = recorded.single().dedupKey
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ? AND dedup_key = ?", Int::class.java, user, dedupKey))
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, recorded.single().momentId))
            assertEquals(
                workers - 1,
                jdbc.queryForObject(
                    "SELECT count FROM live_moment_suppression WHERE user_id = ? AND day = ? AND kind = 'AT_ATTRACTION' AND reason = 'DUPLICATE'",
                    Int::class.java,
                    user,
                    today,
                ),
            )
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `every non-live origin is stored only as a suppression count`() {
        grantAllConsents()
        val place = anyEntity("CITY")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val nonLiveOrigins = LiveOrigin.entries.filterNot { it.isLive }

        for (origin in nonLiveOrigins) {
            val result = recordInTx(
                LiveMomentRecordEvent(
                    userId = user,
                    kind = LiveMomentKind.ARRIVED_CITY,
                    origin = origin,
                    placeEntityId = place,
                    sourceRef = "non-live-${origin.name}",
                    occurredAt = now,
                    observedAt = now,
                    processedAt = now,
                    confidence = LiveConfidence.HIGH,
                    localDate = today,
                    zoneId = ZoneId.of("UTC"),
                ),
            )
            assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN), result)
        }

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
        assertEquals(
            nonLiveOrigins.size,
            jdbc.queryForObject(
                "SELECT count FROM live_moment_suppression WHERE user_id = ? AND day = ? AND kind = 'ARRIVED_CITY' AND reason = 'NOT_LIVE_ORIGIN'",
                Int::class.java,
                user,
                today,
            ),
        )
    }

    @Test
    fun `visible_at delay and paging by visible_at and id work across late uploads and deleted cursors`() {
        grantAllConsents()
        val country = anyEntity("TERRITORIAL_UNIT")
        val city = anyEntity("CITY")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()

        // Moment 1: observed at t-120s, processed at t-100s -> visible at t-55s (already visible at now).
        val m1 = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = "visit-1",
                occurredAt = now.minusSeconds(130),
                observedAt = now.minusSeconds(120),
                processedAt = now.minusSeconds(100),
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Moment 2: observed EARLIER (t-180s), processed LATER (t-60s) -> visible at t-15s (after m1!).
        val m2 = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.NEW_COUNTRY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = country,
                sourceRef = "visit-2",
                occurredAt = now.minusSeconds(190),
                observedAt = now.minusSeconds(180),
                processedAt = now.minusSeconds(60),
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
                payload = LiveMomentPayload(countryEntityId = country, ordinal = 44, denominator = 193),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Moment 3: processed RIGHT NOW -> visible at now + 45s (hidden during 45s Undo window!).
        val m3 = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.COLLECTION_MILESTONE,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = null,
                sourceRef = "visit-3",
                milestoneRef = "COUNTRIES:50",
                occurredAt = now.minusSeconds(5),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
                payload = LiveMomentPayload(count = 50, denominator = 193),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Verify exact 45-second offset in DB on both live_moment and live_moment_outbox.
        val outboxDue = jdbc.queryForObject(
            "SELECT due_at FROM live_moment_outbox WHERE id = ?",
            Timestamp::class.java,
            m3.outboxId,
        )!!.toInstant()
        assertEquals(now.plusSeconds(45), m3.visibleAt)
        assertEquals(now.plusSeconds(45), outboxDue)

        val initialPage = recorder.listVisiblePage(user)
        assertEquals(listOf(m1.momentId, m2.momentId), initialPage.map { it.id }, "m3 is hidden during 45s undo delay; m2 sorts after m1 by visible_at")
        assertEquals(44, initialPage[1].payload.ordinal)
        assertEquals(193, initialPage[1].payload.denominator)

        // Even after soft-deleting cursor moment m1, paging since (m1.visibleAt, m1.momentId) still returns m2!
        recorder.undo(user, m1.momentId)
        val afterCursor = recorder.listVisiblePage(user, afterVisibleAt = m1.visibleAt, afterId = m1.momentId)
        assertEquals(listOf(m2.momentId), afterCursor.map { it.id })
    }

    @Test
    fun `concurrent source transaction cannot publish behind an already consumed visibility cursor`() {
        grantAllConsents()
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        fun event(kind: LiveMomentKind, entity: UUID?, seconds: Long, milestone: String? = null) =
            LiveMomentRecordEvent(
                userId = user, kind = kind, origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = entity, sourceRef = UUID.randomUUID().toString(),
                occurredAt = now.minusSeconds(seconds + 10), observedAt = now.minusSeconds(seconds + 5),
                processedAt = now.minusSeconds(seconds), confidence = LiveConfidence.USER_CONFIRMED,
                localDate = now.atZone(ZoneOffset.UTC).toLocalDate(), zoneId = ZoneId.of("UTC"),
                milestoneRef = milestone,
                payload = when (kind) {
                    LiveMomentKind.NEW_COUNTRY -> LiveMomentPayload(countryEntityId = entity, ordinal = 44, denominator = 193)
                    LiveMomentKind.COLLECTION_MILESTONE -> LiveMomentPayload(count = 50, denominator = 193)
                    else -> LiveMomentPayload()
                },
            )
        val baseline = recordInTx(event(LiveMomentKind.ARRIVED_CITY, anyEntity("CITY"), 180)) as LiveMomentRecordResult.Recorded
        val pending = event(LiveMomentKind.NEW_COUNTRY, anyEntity("TERRITORIAL_UNIT"), 90)
        val older = event(LiveMomentKind.COLLECTION_MILESTONE, null, 120, "COUNTRIES:50")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val held = pool.submit<LiveMomentRecordResult.Recorded> {
                requireNotNull(transactions.execute {
                    val result = recorder.record(pending) as LiveMomentRecordResult.Recorded
                    entered.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                    result
                })
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            // The first result is already past its nominal Undo delay but not committed.
            assertEquals(listOf(baseline.momentId), recorder.listVisiblePage(user).map { it.id })
            val blocked = assertThrows(org.springframework.dao.DataAccessException::class.java) {
                transactions.execute {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'")
                    recorder.record(older)
                }
            }
            assertEquals("55P03", generateSequence<Throwable>(blocked) { it.cause }
                .filterIsInstance<java.sql.SQLException>().first().sqlState)
            release.countDown()
            val first = held.get(10, TimeUnit.SECONDS)
            recorder.undo(user, first.momentId)
            val second = recordInTx(older) as LiveMomentRecordResult.Recorded
            assertEquals(first.visibleAt.plusNanos(1_000), second.visibleAt)
            assertEquals(second.visibleAt, second.outboxDueAt)
            assertEquals(listOf(second.momentId), recorder.listVisiblePage(
                user, afterVisibleAt = first.visibleAt, afterId = first.momentId,
            ).map { it.id })
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `owner DELETE endpoint soft-deletes moment and undrained outbox row while isolating other accounts`() {
        grantAllConsents(user)
        grantAllConsents(otherUser)
        val city = anyEntity("CITY")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()

        val visit = visits.create(user, CreateVisitCommand(geoEntityId = city, precision = VisitDatePrecision.EXACT_DAY, startsOn = today, endsOn = today))
        val mine = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = visit.id.toString(),
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        val foreign = recordInTx(
            LiveMomentRecordEvent(
                userId = otherUser,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = "other-visit",
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Foreign, unknown, and malformed IDs.
        assertEquals(404, deleteMomentHttp(foreign.momentId.toString()).statusCode())
        assertEquals(404, deleteMomentHttp(UUID.randomUUID().toString()).statusCode())
        assertEquals(400, deleteMomentHttp("not-a-uuid").statusCode())
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, foreign.momentId))

        // Owner Undo succeeds with 204 + no-store, soft-deletes moment, deletes undrained outbox row, keeps visit.
        val deleted = deleteMomentHttp(mine.momentId.toString())
        assertEquals(204, deleted.statusCode(), deleted.body())
        assertEquals("no-store", deleted.headers().firstValue("Cache-Control").orElse(""))
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, mine.momentId))
        assertEquals(2, jdbc.queryForObject("SELECT revision FROM live_moment WHERE id = ?", Int::class.java, mine.momentId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, mine.momentId))
        assertEquals(visit.id, visits.findOne(user, visit.id).id, "Undo must keep the underlying visit")

        // Second delete returns 404 (same as unknown/foreign).
        assertEquals(404, deleteMomentHttp(mine.momentId.toString()).statusCode())
    }

    @Test
    fun `moving a live visit to another day soft-deletes its moment and enqueues nothing`() {
        grantAllConsents()
        val place = anyAttractionOrCity()
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val visit = visits.create(
            user,
            CreateVisitCommand(geoEntityId = place, precision = VisitDatePrecision.EXACT_DAY, startsOn = today, endsOn = today),
        )
        val recorded = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.AT_ATTRACTION,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = place,
                sourceRef = visit.id.toString(),
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Notes-only update on the same day keeps the live moment active.
        val afterNotes = visits.update(
            user,
            visit.id,
            UpdateVisitCommand(
                rowVersion = visit.rowVersion,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = today,
                endsOn = today,
                notes = "Sunny afternoon",
            ),
        )
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, recorded.momentId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, recorded.momentId))

        // Moving the visit to another day soft-deletes the moment, removes its outbox row, and enqueues nothing.
        val yesterday = today.minusDays(1)
        visits.update(
            user,
            visit.id,
            UpdateVisitCommand(
                rowVersion = afterNotes.rowVersion,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = yesterday,
                endsOn = yesterday,
            ),
        )
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, recorded.momentId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
    }

    @Test
    fun `actual country scope edits retract moments while reordered or repeated sides keep them`() {
        grantAllConsents()
        val sides = jdbc.query(
            "SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' AND lifecycle_status = 'ACTIVE' ORDER BY canonical_name, id LIMIT 2",
            { rs, _ -> rs.getObject(1, UUID::class.java) },
        )
        assertEquals(2, sides.size)
        val place = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'TV-1061 boundary fixture', 'ACTIVE')", place)
        for (side in sides) jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
            UUID.randomUUID(), side, place,
        )
        try {
            val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
            val today = now.atZone(ZoneOffset.UTC).toLocalDate()
            val create = CreateVisitCommand(geoEntityId = place, precision = VisitDatePrecision.EXACT_DAY, startsOn = today, endsOn = today, stayGroupId = UUID.randomUUID(), countryGeoEntityIds = sides)
            val initial = visits.create(user, create)
            fun record(country: UUID): UUID = (recordInTx(LiveMomentRecordEvent(
                userId = user, kind = LiveMomentKind.NEW_COUNTRY, origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = country, sourceRef = initial.id.toString(), occurredAt = now.minusSeconds(5),
                observedAt = now, processedAt = now, confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today, zoneId = ZoneId.of("UTC"), payload = LiveMomentPayload(countryEntityId = country, ordinal = 10, denominator = 193),
            )) as LiveMomentRecordResult.Recorded).momentId
            fun active(id: UUID): Boolean = jdbc.queryForObject("SELECT deleted_at IS NULL FROM live_moment WHERE id = ?", Boolean::class.java, id) == true
            fun outbox(id: UUID): Int? = jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, id)
            val first = record(sides.first())
            val same = visits.update(user, initial.id, UpdateVisitCommand(initial.rowVersion, initial.precision, today, today, countryGeoEntityIds = sides.reversed()))
            assertTrue(active(first))
            assertEquals(1, outbox(first))
            val changed = visits.update(user, initial.id, UpdateVisitCommand(same.rowVersion, same.precision, today, today, countryGeoEntityIds = listOf(sides.last())))
            assertFalse(active(first))
            assertEquals(0, outbox(first))
            val second = record(sides.last())
            val retry = visits.create(user, create.copy(countryGeoEntityIds = listOf(sides.last())))
            assertEquals(changed.id, retry.id)
            assertTrue(active(second))
            assertEquals(1, outbox(second))
            assertEquals(changed.id, visits.create(user, create.copy(countryGeoEntityIds = listOf(sides.first()))).id)
            assertFalse(active(second))
            assertEquals(0, outbox(second))
        } finally {
            reset()
            jdbc.update("DELETE FROM geo_entity_relationship WHERE child_geo_entity_id = ? AND source_code = 'TEST'", place)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", place)
        }
    }

    @Test
    fun `delete-and-restore of a visit soft-deletes moments and never re-announces a permanent key`() {
        grantAllConsents()
        val city = anyEntity("CITY")
        val country = anyEntity("TERRITORIAL_UNIT")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val visit = visits.create(
            user,
            CreateVisitCommand(geoEntityId = city, precision = VisitDatePrecision.EXACT_DAY, startsOn = today, endsOn = today),
        )

        val cityMoment = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = visit.id.toString(),
                occurredAt = now.minusSeconds(15),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        val newCountry = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.NEW_COUNTRY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = country,
                sourceRef = visit.id.toString(),
                occurredAt = now.minusSeconds(15),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
                payload = LiveMomentPayload(countryEntityId = country, ordinal = 10, denominator = 193),
            ),
        ) as LiveMomentRecordResult.Recorded

        val milestone = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.COLLECTION_MILESTONE,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = null,
                sourceRef = visit.id.toString(),
                milestoneRef = "COUNTRIES:10",
                occurredAt = now.minusSeconds(15),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
                payload = LiveMomentPayload(count = 10, denominator = 193),
            ),
        ) as LiveMomentRecordResult.Recorded

        // Soft-deleting the visit retracts all moments sourced from it and deletes their undrained outbox rows.
        visits.softDelete(user, visit.id)
        for (id in listOf(cityMoment.momentId, newCountry.momentId, milestone.momentId)) {
            assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, id))
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))

        // Restoring the visit brings back the visit without un-deleting any moment or enqueuing anything.
        trash.restore(user, visit.activityId)
        assertEquals(visit.id, visits.findOne(user, visit.id).id)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ? AND deleted_at IS NULL", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))

        // Re-attempting the permanent keys (even on a new live visit on a later day) is always suppressed as DUPLICATE.
        val retryCountry = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.NEW_COUNTRY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = country,
                sourceRef = UUID.randomUUID().toString(),
                occurredAt = now.minusSeconds(5),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today.plusDays(1),
                zoneId = ZoneId.of("UTC"),
            ),
        )
        val retryMilestone = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.COLLECTION_MILESTONE,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = null,
                sourceRef = UUID.randomUUID().toString(),
                milestoneRef = "COUNTRIES:10",
                occurredAt = now.minusSeconds(5),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today.plusDays(1),
                zoneId = ZoneId.of("UTC"),
            ),
        )
        assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.DUPLICATE), retryCountry)
        assertEquals(LiveMomentRecordResult.Suppressed(SuppressionReason.DUPLICATE), retryMilestone)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
    }

    @Test
    fun `flight correction and activity soft-delete retract flight and visit moments in the same transaction`() {
        grantAllConsents()
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()

        fun createTimedFlight(day: String): UUID = manualFlights.create(
            user,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO381",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment("${day}T08:00"),
                arrival = ManualFlightMoment("${day}T09:45"),
                status = FlightStatus.PLANNED,
                timePrecision = FlightTimePrecision.EXACT_INSTANT,
            ),
        ).id

        fun recordFlightMoment(flightId: UUID, kind: LiveMomentKind = LiveMomentKind.LANDED): UUID {
            val res = recordInTx(
                LiveMomentRecordEvent(
                    userId = user,
                    kind = kind,
                    origin = LiveOrigin.LIVE_FLIGHT_STATE,
                    placeEntityId = null,
                    sourceRef = flightId.toString(),
                    occurredAt = now.minusSeconds(30),
                    observedAt = now,
                    processedAt = now,
                    confidence = LiveConfidence.USER_CONFIRMED,
                    localDate = today,
                    zoneId = ZoneId.of("Europe/Berlin"),
                ),
            ) as LiveMomentRecordResult.Recorded
            return res.momentId
        }

        // 1. Registration-only correction keeps moment active; CANCELLED retracts it.
        val cancelledFlight = createTimedFlight("2026-01-10")
        val cancelledMoment = recordFlightMoment(cancelledFlight, LiveMomentKind.UPCOMING_COUNTRY)
        val v0 = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, cancelledFlight)!!
        flightCorrections.correct(user, cancelledFlight, FlightCorrectionCommand(expectedVersion = v0, actualAircraftRegistration = "SP-LWA"))
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, cancelledMoment))
        flightCorrections.correct(user, cancelledFlight, FlightCorrectionCommand(expectedVersion = v0 + 1, status = FlightStatus.CANCELLED))
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, cancelledMoment))

        // 2. DIVERTED (route change) retracts moment.
        val divertedFlight = createTimedFlight("2026-01-11")
        val divertedMoment = recordFlightMoment(divertedFlight, LiveMomentKind.LANDED)
        val vDiv = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, divertedFlight)!!
        flightCorrections.correct(
            user,
            divertedFlight,
            FlightCorrectionCommand(expectedVersion = vDiv, status = FlightStatus.DIVERTED, actualDestinationIata = "CDG"),
        )
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, divertedMoment))

        // 3. Completing on the same local date preserves the flight moment; moving to another day retracts it.
        val movedFlight = createTimedFlight("2026-01-12")
        val movedMoment = recordFlightMoment(movedFlight, LiveMomentKind.UPCOMING_COUNTRY)
        val vMoved = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, movedFlight)!!
        flightCorrections.correct(
            user,
            movedFlight,
            FlightCorrectionCommand(
                expectedVersion = vMoved,
                status = FlightStatus.COMPLETED,
                actualDeparture = FlightMomentInput("2026-01-12T08:05", "Europe/Warsaw", "+01:00"),
                actualArrival = FlightMomentInput("2026-01-12T09:50", "Europe/Berlin", "+01:00"),
            ),
        )
        assertNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, movedMoment))
        flightCorrections.correct(
            user,
            movedFlight,
            FlightCorrectionCommand(
                expectedVersion = vMoved + 1,
                status = FlightStatus.COMPLETED,
                actualDeparture = FlightMomentInput("2026-01-13T08:00", "Europe/Warsaw", "+01:00"),
                actualArrival = FlightMomentInput("2026-01-13T09:45", "Europe/Berlin", "+01:00"),
            ),
        )
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, movedMoment))

        // 4. Untimed DATE_ONLY flight date change also retracts moment.
        val dateOnlyFlight = manualFlights.create(
            user,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO383",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment("2026-01-15"),
                arrival = ManualFlightMoment("2026-01-15"),
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.DATE_ONLY,
            ),
        ).id
        val dateOnlyMoment = recordFlightMoment(dateOnlyFlight, LiveMomentKind.LANDED)
        val vDateOnly = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, dateOnlyFlight)!!
        flightCorrections.correct(
            user,
            dateOnlyFlight,
            FlightCorrectionCommand(
                expectedVersion = vDateOnly,
                departureDate = "2026-01-16",
                arrivalDate = "2026-01-16",
            ),
        )
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, dateOnlyMoment))

        // 5. FlightExtrasService.remove -> ActivityTrashService.softDelete retracts flight moment.
        val removedFlight = createTimedFlight("2026-01-14")
        val removedMoment = recordFlightMoment(removedFlight, LiveMomentKind.LANDED)
        flightExtras.remove(user, removedFlight)
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, removedMoment))

        // 6. SyncMutationService ACTIVITY_SOFT_DELETE -> ActivityTrashService.softDelete retracts visit moment.
        val city = anyEntity("CITY")
        val syncVisit = visits.create(user, CreateVisitCommand(geoEntityId = city, precision = VisitDatePrecision.EXACT_DAY, startsOn = today, endsOn = today))
        val syncMoment = (recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = syncVisit.id.toString(),
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded).momentId
        sync.apply(
            user,
            SyncMutationCommand(
                clientMutationId = UUID.randomUUID(),
                mutationType = "ACTIVITY_SOFT_DELETE",
                activitySoftDelete = SyncActivitySoftDeletePayload(syncVisit.activityId),
            ),
        )
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, syncMoment))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
    }

    @Test
    fun `recorder requires caller transaction and rolls back atomically with caller failure`() {
        grantAllConsents()
        val city = anyEntity("CITY")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val event = LiveMomentRecordEvent(
            userId = user,
            kind = LiveMomentKind.ARRIVED_CITY,
            origin = LiveOrigin.LIVE_HERE_NOW,
            placeEntityId = city,
            sourceRef = "tx-rollback-visit",
            occurredAt = now.minusSeconds(10),
            observedAt = now,
            processedAt = now,
            confidence = LiveConfidence.USER_CONFIRMED,
            localDate = today,
            zoneId = ZoneId.of("UTC"),
        )

        assertThrows(IllegalTransactionStateException::class.java) { recorder.record(event) }
        assertThrows(IllegalTransactionStateException::class.java) { recorder.retract(user, "tx-rollback-visit") }

        assertThrows(IllegalStateException::class.java) {
            transactions.executeWithoutResult {
                recorder.record(event)
                throw IllegalStateException("Simulated caller write failure")
            }
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
    }

    @Test
    fun `daily purge deletes suppressions older than 30 days and account erasure leaves no row`() {
        grantAllConsents(user)
        grantAllConsents(otherUser)
        val city = anyEntity("CITY")
        val country = anyEntity("TERRITORIAL_UNIT")
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()

        // Seed suppressions on day - 31 (expired), day - 30 (kept), and today (kept).
        jdbc.update(
            "INSERT INTO live_moment_suppression(user_id, day, kind, reason, count) VALUES (?, ?, 'AT_ATTRACTION', 'NO_CONSENT', 3)",
            user, today.minusDays(31),
        )
        jdbc.update(
            "INSERT INTO live_moment_suppression(user_id, day, kind, reason, count) VALUES (?, ?, 'AT_ATTRACTION', 'NO_CONSENT', 2)",
            user, today.minusDays(30),
        )
        jdbc.update(
            "INSERT INTO live_moment_suppression(user_id, day, kind, reason, count) VALUES (?, ?, 'LANDED', 'NOT_LIVE_ORIGIN', 4)",
            otherUser, today,
        )

        assertEquals(1, recorder.purgeExpiredSuppressions())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, user))

        // Seed active + soft-deleted permanent moments + outbox rows for both accounts.
        val erasedActive = recordInTx(
            LiveMomentRecordEvent(
                userId = otherUser,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = "erase-1",
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded
        val erasedPermanent = recordInTx(
            LiveMomentRecordEvent(
                userId = otherUser,
                kind = LiveMomentKind.NEW_COUNTRY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = country,
                sourceRef = "erase-2",
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
                payload = LiveMomentPayload(countryEntityId = country, ordinal = 1, denominator = 193),
            ),
        ) as LiveMomentRecordResult.Recorded
        // Mark the second outbox drained, then soft-delete the permanent moment to ensure erasure wipes drained + soft-deleted rows too.
        jdbc.update("UPDATE live_moment_outbox SET drained_at = ? WHERE id = ?", Timestamp.from(now), erasedPermanent.outboxId)
        recorder.undo(otherUser, erasedPermanent.momentId)

        val survivor = recordInTx(
            LiveMomentRecordEvent(
                userId = user,
                kind = LiveMomentKind.ARRIVED_CITY,
                origin = LiveOrigin.LIVE_HERE_NOW,
                placeEntityId = city,
                sourceRef = "keep-1",
                occurredAt = now.minusSeconds(10),
                observedAt = now,
                processedAt = now,
                confidence = LiveConfidence.USER_CONFIRMED,
                localDate = today,
                zoneId = ZoneId.of("UTC"),
            ),
        ) as LiveMomentRecordResult.Recorded

        val counts = archive.eraseAccount(otherUser).deletedCounts
        assertEquals(2, counts["live_moment"])
        assertEquals(2, counts["live_moment_outbox"])
        assertEquals(1, counts["live_moment_suppression"])
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, otherUser))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id IN (?, ?)", Int::class.java, erasedActive.momentId, erasedPermanent.momentId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, otherUser))

        // Surviving account keeps its moments, outbox and suppressions intact.
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE id = ?", Int::class.java, survivor.momentId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE id = ?", Int::class.java, survivor.outboxId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, user))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_live_moment_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
