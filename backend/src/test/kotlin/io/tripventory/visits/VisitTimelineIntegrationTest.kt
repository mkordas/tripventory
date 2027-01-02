package io.tripventory.visits

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.visits.application.AutoVisitCommitService
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.application.VisitTimelineService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DelegatingDataSource
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    properties = ["tripventory.autovisit.auto-enabled=true"]
)
@ActiveProfiles("local")
class VisitTimelineIntegrationTest {
    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var timelineService: VisitTimelineService

    @Autowired
    private lateinit var timelineLock: UserTimelineLock

    @Autowired
    private lateinit var autoVisits: AutoVisitCommitService

    @Autowired
    private lateinit var liveMoments: LiveMomentRecorder

    @Autowired
    private lateinit var sharingCircles: SharingCircleService

    @Autowired
    private lateinit var visitService: VisitEpisodeService

    private val userId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val otherUserId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @BeforeEach
    fun cleanData() {
        for (uid in listOf(userId, otherUserId)) {
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ? AND parent_episode_id IS NOT NULL", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
        }
    }

    @Test
    fun `visit list localizes repeated places with a single database read and existing fallbacks`() {
        fun place(canonical: String, vararg names: Pair<String, String>): UUID {
            val id = UUID.randomUUID()
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?)", id, canonical)
            for ((tag, name) in names) {
                jdbc.update(
                    """INSERT INTO geo_entity_name
                           (id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
                        VALUES (?, ?, ?, ?, 'LOCAL', 'TRIPVENTORY_TEST', TRUE)""",
                    UUID.randomUUID(), id, name, tag
                )
            }
            return id
        }
        fun visit(place: UUID, day: Int, owner: UUID = userId, deleted: Boolean = false): UUID {
            val id = UUID.randomUUID()
            val activity = UUID.randomUUID()
            insertVisit(id, activity, owner, place, LocalDate.of(2025, 1, day))
            if (deleted) jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", activity)
            return id
        }

        val exact = place("Exact canonical", "ga" to "Irish base", "ga-IE" to "Irish exact", "en" to "Exact English")
        val base = place("Base canonical", "ga" to "Irish only base", "en" to "Base English")
        val english = place("English canonical", "en" to "English only")
        val unknown = place("Canonical only")
        val first = visit(exact, 10)
        val repeated = visit(exact, 20)
        val fallback = visit(base, 12)
        val englishFallback = visit(english, 13)
        val canonicalFallback = visit(unknown, 14)
        visit(exact, 23, otherUserId)
        visit(exact, 29, deleted = true)

        var databaseReads = 0
        val countedSource = object : DelegatingDataSource(requireNotNull(jdbc.dataSource)) {
            override fun getConnection(): Connection {
                databaseReads++
                return super.getConnection()
            }
        }
        val service = VisitEpisodeService(JdbcTemplate(countedSource), timelineLock, autoVisits, liveMoments)
        val listed = service.listWithNames(userId, "fr;q=0.1, ga-IE;q=1.0")
        assertEquals(1, databaseReads, "visit list must not resolve a name with one additional query per row")
        assertEquals(listOf(repeated, canonicalFallback, englishFallback, fallback, first), listed.map { it.episode.id })
        assertEquals(listOf("Irish exact", "Canonical only", "English only", "Irish only base", "Irish exact"),
            listed.map { it.placeName })
    }

    @Test
    fun `timeline merges explicit visits and completed historical stops while applying ownership lifecycle and language filters`() {
        val cityId = jdbc.query(
            """SELECT id FROM geo_entity
                 WHERE entity_type = 'CITY' AND lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')
                 ORDER BY canonical_name LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        ).firstOrNull()
        assertNotNull(cityId, "the test catalogue must contain at least one city")
        val city = requireNotNull(cityId)
        val spanishName = "Nombre de prueba"
        jdbc.update(
            """INSERT INTO geo_entity_name(
                   id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name
               ) VALUES (?, ?, ?, 'es', 'LOCAL', 'TRIPVENTORY_TEST', TRUE)""".trimIndent(),
            UUID.randomUUID(), city, spanishName
        )

        val parentVisitId = UUID.fromString("33333333-0000-4000-8000-000000000001")
        val childVisitId = UUID.fromString("33333333-0000-4000-8000-000000000002")
        insertVisit(parentVisitId, UUID.fromString("33333333-0000-4000-8000-000000000011"), userId, city, LocalDate.parse("2025-01-10"))
        insertVisit(
            childVisitId,
            UUID.fromString("33333333-0000-4000-8000-000000000012"),
            userId,
            city,
            LocalDate.parse("2025-01-11"),
            parentVisitId
        )

        // A departure-only stop still has a meaningful date and must sort with dated events.
        val historicalActivityId = UUID.fromString("33333333-0000-4000-8000-000000000021")
        val historicalTripId = UUID.fromString("33333333-0000-4000-8000-000000000022")
        insertActivity(historicalActivityId, userId, "CAR_TRIP", "COMPLETED")
        jdbc.update(
            """INSERT INTO road_trip_entry(
                   id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on
               ) VALUES (?, ?, ?, 'Historical journey', 'HISTORICAL_CITIES', 'COMPLETED', ?, ?)""".trimIndent(),
            historicalTripId, userId, historicalActivityId, LocalDate.parse("2026-07-01"), LocalDate.parse("2026-07-10")
        )
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id, arrival_on, departure_on)
               VALUES (?, ?, ?, 0, ?, NULL, ?)""".trimIndent(),
            UUID.fromString("33333333-0000-4000-8000-000000000023"),
            historicalTripId, userId, city, LocalDate.parse("2026-07-10")
        )

        // A GPS recording is deliberately not a visit-history event.
        val gpsActivityId = UUID.fromString("33333333-0000-4000-8000-000000000031")
        insertActivity(gpsActivityId, userId, "CAR_TRIP", "COMPLETED")
        val gpsTripId = UUID.fromString("33333333-0000-4000-8000-000000000032")
        jdbc.update(
            """INSERT INTO road_trip_entry(
                   id, user_id, activity_id, title, capture_mode, status, started_at
               ) VALUES (?, ?, ?, 'GPS trace', 'GPS_RECORDING', 'RECORDING', now())""".trimIndent(),
            gpsTripId, userId, gpsActivityId
        )
        // Even if a malformed/legacy row has a city stop attached, GPS capture mode is not visit history.
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id)
               VALUES (?, ?, ?, 0, ?)""".trimIndent(),
            UUID.fromString("33333333-0000-4000-8000-000000000033"), gpsTripId, userId, city
        )

        // Soft-deleted visits and stops must stay out of the timeline.
        val deletedVisitActivityId = UUID.fromString("33333333-0000-4000-8000-000000000041")
        insertVisit(
            UUID.fromString("33333333-0000-4000-8000-000000000042"),
            deletedVisitActivityId, userId, city, LocalDate.parse("2026-08-01")
        )
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", deletedVisitActivityId)
        val deletedTripActivityId = UUID.fromString("33333333-0000-4000-8000-000000000051")
        val deletedTripId = UUID.fromString("33333333-0000-4000-8000-000000000052")
        insertActivity(deletedTripActivityId, userId, "CAR_TRIP", "SOFT_DELETED", deleted = true)
        jdbc.update(
            """INSERT INTO road_trip_entry(
                   id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on
               ) VALUES (?, ?, ?, 'Deleted journey', 'HISTORICAL_CITIES', 'COMPLETED', ?, ?)""".trimIndent(),
            deletedTripId, userId, deletedTripActivityId, LocalDate.parse("2026-08-01"), LocalDate.parse("2026-08-02")
        )
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id)
               VALUES (?, ?, ?, 0, ?)""".trimIndent(),
            UUID.fromString("33333333-0000-4000-8000-000000000053"), deletedTripId, userId, city
        )

        val foreignActivityId = UUID.fromString("44444444-0000-4000-8000-000000000011")
        insertVisit(
            UUID.fromString("44444444-0000-4000-8000-000000000012"),
            foreignActivityId, otherUserId, city, LocalDate.parse("2026-09-01")
        )
        val foreignTripActivityId = UUID.fromString("44444444-0000-4000-8000-000000000021")
        val foreignTripId = UUID.fromString("44444444-0000-4000-8000-000000000022")
        insertActivity(foreignTripActivityId, otherUserId, "CAR_TRIP", "COMPLETED")
        jdbc.update(
            """INSERT INTO road_trip_entry(
                   id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on
               ) VALUES (?, ?, ?, 'Another account journey', 'HISTORICAL_CITIES', 'COMPLETED', ?, ?)""".trimIndent(),
            foreignTripId, otherUserId, foreignTripActivityId, LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-02")
        )
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id)
               VALUES (?, ?, ?, 0, ?)""".trimIndent(),
            UUID.fromString("44444444-0000-4000-8000-000000000023"), foreignTripId, otherUserId, city
        )

        val result = timelineService.list(userId, "es-ES")
        assertEquals(3, result.size, "only the two explicit visits and one completed historical stop belong in the timeline")
        assertEquals("TRANSPORT_STOP", result.first().eventType)
        assertEquals(LocalDate.parse("2026-07-10"), result.first().endsOn)
        assertEquals(null, result.first().startsOn)
        assertEquals(spanishName, result.first().placeName)
        assertTrue(result.none { it.id.contains("GPS") })
        assertTrue(result.none { it.startsOn == LocalDate.parse("2026-08-01") || it.startsOn == LocalDate.parse("2026-09-01") })

        val linkedManualVisit = result.single { it.id == "visit:$childVisitId" }
        assertEquals("USER_RECORDED", linkedManualVisit.confidence, "a parent link must not relabel a MANUAL_USER visit")
        assertEquals("VISIT", linkedManualVisit.eventType)
        assertFalse(result.any { it.id.contains("33333333-0000-4000-8000-000000000042") })
    }

    @Test
    fun `ordinary visits with today or past dates never record live moments even with active PLACES consent`() {
        val cityId = requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND lifecycle_status = 'ACTIVE' ORDER BY canonical_name LIMIT 1",
                UUID::class.java,
            ),
        )
        jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", userId)
        jdbc.update("DELETE FROM live_moment WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)", userId)
        jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", userId)

        val circleId = UUID.fromString(sharingCircles.createCircle(userId, "Family").id)
        sharingCircles.grantConsent(userId, circleId, LiveConsentKind.PLACES, null)

        val today = LocalDate.now(java.time.ZoneOffset.UTC)
        visitService.create(
            userId,
            CreateVisitCommand(
                geoEntityId = cityId,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = today,
                endsOn = today,
            ),
        )
        visitService.create(
            userId,
            CreateVisitCommand(
                geoEntityId = cityId,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = today.minusDays(5),
                endsOn = today.minusDays(5),
                allowRepeat = true,
            ),
        )

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, userId))
    }

    private fun insertActivity(
        activityId: UUID,
        ownerId: UUID,
        type: String,
        status: String,
        deleted: Boolean = false
    ) {
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, deleted_at)
               VALUES (?, ?, ?, ?, CASE WHEN ? THEN now() ELSE NULL END)""".trimIndent(),
            activityId, ownerId, type, status, deleted
        )
    }

    private fun insertVisit(
        visitId: UUID,
        activityId: UUID,
        ownerId: UUID,
        geoEntityId: UUID,
        date: LocalDate,
        parentId: UUID? = null
    ) {
        insertActivity(activityId, ownerId, "VISIT", "COMPLETED")
        jdbc.update(
            """INSERT INTO visit_episode(
                   id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on,
                   parent_episode_id, source
               ) VALUES (?, ?, ?, ?, 'EXACT_DAY', ?, ?, ?, 'MANUAL_USER')""".trimIndent(),
            visitId, ownerId, activityId, geoEntityId, date, date, parentId
        )
    }

    companion object {
        @field:Container
        @JvmField
        val postgis: PostgreSQLContainer = PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")

        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgis::getJdbcUrl)
            registry.add("spring.datasource.username", postgis::getUsername)
            registry.add("spring.datasource.password", postgis::getPassword)
        }
    }
}
