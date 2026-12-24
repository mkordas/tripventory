package io.tripventory.story.signature

import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitSource
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class SignaturePlacesIntegrationTest {

    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var importer: SignaturePlaceCatalogImporter
    @Autowired private lateinit var engine: SignaturePlaceEngine
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var footprints: UserFootprintService

    @Autowired private lateinit var archive: io.tripventory.archive.application.PersonalArchiveService

    private val userId = UUID.randomUUID()
    private lateinit var italyId: UUID
    private lateinit var sienaCityId: UUID
    private lateinit var sienaUnescoId: UUID
    private lateinit var veniceCityId: UUID
    private lateinit var veniceUnescoId: UUID
    private val ownedIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        ownedIds.clear()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", userId)
        italyId = jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'ITA' LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        ).firstOrNull() ?: UUID.randomUUID().also { id ->
            ownedIds += id
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', 'Italy', 'ACTIVE')", id)
            jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', 'IT', 'ITA')", id)
        }

        val (sCity, sUnesco) = seedCityAndUnesco("Siena", "6541466", "Historic Centre of Siena", "717")
        sienaCityId = sCity
        sienaUnescoId = sUnesco
        val (vCity, vUnesco) = seedCityAndUnesco("Venice", null, "Venice and its Lagoon", "394")
        veniceCityId = vCity
        veniceUnescoId = vUnesco
        importer.reconcileLinks()
    }

    @org.junit.jupiter.api.AfterEach
    fun cleanUp() {
        archive.eraseAccount(userId)
        ownedIds.forEach { id ->
            jdbc.update("DELETE FROM geo_entity_external_id WHERE geo_entity_id = ?", id)
            jdbc.update("DELETE FROM geo_entity_relationship WHERE parent_geo_entity_id = ? OR child_geo_entity_id = ?", id, id)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", id)
        }
    }

    @Test
    fun `writes WITHIN_CITY_BOUNDARY links and implies city from attraction visit`() {
        val eqs = engine.lookupCityEquivalents(listOf(sienaCityId, veniceCityId))
        assertEquals(2, eqs.size)
        val siena = eqs.single { it.cityGeoEntityId == sienaCityId.toString() }
        assertEquals(sienaUnescoId.toString(), siena.attractionGeoEntityId)
        assertEquals(1300, siena.historicalFromYear)

        // Visiting Historic Centre of Siena implies Siena city in footprint at read time.
        visits.create(
            userId,
            CreateVisitCommand(
                geoEntityId = sienaUnescoId,
                precision = VisitDatePrecision.MONTH_RANGE,
                startsOn = LocalDate.of(1994, 7, 1),
                endsOn = LocalDate.of(1994, 9, 30),
                source = VisitSource.TRAVEL_STORY,
                dateSemantics = VisitDateSemantics.WINDOW
            )
        )
        val fp = footprints.footprint(userId)
        assertTrue(sienaUnescoId.toString() in fp.places.keys)
        assertTrue(sienaCityId.toString() in fp.cities.keys, "WITHIN_CITY_BOUNDARY must imply Siena city at read time")
        assertTrue(italyId.toString() in fp.territorialUnits.keys)
    }

    @Test
    fun `substitutes city with attraction by default, supports Just the town, and suppresses on transit`() {
        val baseVisit = StoryVisitDraftDto(
            clientKey = "j1-v-1",
            rawMention = "Siena",
            geoEntityId = sienaCityId.toString(),
            displayName = "Siena",
            entityType = "CITY",
            countryCode = "ITA",
            time = StoryTimeDto(precision = "YEAR", startsOn = "1994-01-01", endsOn = "1994-12-31")
        )
        // Default OD-64 substitution
        val substituted = engine.enrichVisitsWithCityEquivalents(listOf(baseVisit), emptySet(), 1994, emptySet()).single()
        assertEquals(sienaUnescoId.toString(), substituted.geoEntityId)
        assertEquals("ATTRACTION", substituted.entityType)
        assertEquals(sienaCityId.toString(), substituted.mappedFromCityId)
        assertFalse(substituted.justTheTown)

        // A live review edit starts from an already mapped attraction, not the
        // original raw city. The same canonical identity must round-trip.
        assertTrue(engine.isReviewedCityEquivalent(substituted, 1994))
        val optOut = engine.enrichVisitsWithCityEquivalents(
            listOf(substituted.copy(justTheTown = true)), emptySet(), 1994, setOf("j1-v-1")).single()
        assertEquals(sienaCityId.toString(), optOut.geoEntityId)
        assertNull(optOut.mappedFromCityId)
        assertTrue(optOut.justTheTown)
        assertFalse(engine.isReviewedCityEquivalent(optOut, 1994))
        val predates = substituted.copy(time = StoryTimeDto(precision = "YEAR",
            startsOn = "1100-01-01", endsOn = "1100-12-31"))
        assertFalse(engine.isReviewedCityEquivalent(predates, null))
        assertEquals(sienaCityId.toString(),
            engine.enrichVisitsWithCityEquivalents(listOf(predates), emptySet(), null, emptySet()).single().geoEntityId)
        val changedIdentity = substituted.copy(geoEntityId = veniceUnescoId.toString())
        assertFalse(engine.isReviewedCityEquivalent(changedIdentity, 1994))

        // "Just the town" toggle keeps the city as a single item, and removing the key flips back cleanly (no sticky-ON).
        val townOnly = engine.enrichVisitsWithCityEquivalents(listOf(baseVisit), emptySet(), 1994, setOf("j1-v-1")).single()
        assertEquals(sienaCityId.toString(), townOnly.geoEntityId)
        assertEquals("CITY", townOnly.entityType)
        assertNull(townOnly.mappedFromCityId)
        assertTrue(townOnly.justTheTown)

        val flippedBack = engine.enrichVisitsWithCityEquivalents(listOf(townOnly), emptySet(), 1994, emptySet()).single()
        assertEquals(sienaUnescoId.toString(), flippedBack.geoEntityId)
        assertEquals("ATTRACTION", flippedBack.entityType)
        assertFalse(flippedBack.justTheTown)

        // Alpha-2 country code ("IT") from JdbcPlaceCandidateResolver must resolve cleanly against ISO-3 signature rules.
        val journeyWithAlpha2 = io.tripventory.shared.api.StoryJourneyDraftDto(
            clientKey = "j-alpha2",
            title = "Rome check",
            time = StoryTimeDto(precision = "YEAR", startsOn = "2020-01-01", endsOn = "2020-12-31"),
            visits = listOf(
                StoryVisitDraftDto(
                    clientKey = "v-rome",
                    rawMention = "Rome",
                    geoEntityId = UUID.randomUUID().toString(),
                    displayName = "Rome",
                    entityType = "CITY",
                    countryCode = "IT"
                )
            )
        )
        // §4.6 conflated ref 91 must be returned unselected only (never preselected).
        val ref91Exists = jdbc.queryForObject("SELECT count(*) FROM place_detail WHERE unesco_ref = '91'", Int::class.java) ?: 0
        if (ref91Exists == 0) {
            val colosseumId = UUID.randomUUID()
            ownedIds += colosseumId
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Historic Centre of Rome', 'ACTIVE')", colosseumId)
            jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '91')", colosseumId)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')", UUID.randomUUID(), italyId, colosseumId)
        }
        val romeSuggestions = engine.suggestForJourneys(listOf(journeyWithAlpha2), emptySet(), emptySet(), emptySet())
        assertTrue(romeSuggestions.any { it.targetUnescoRef == "91" && !it.preselected && !it.selected })

        // Transit suppresses substitution
        val transit = engine.enrichVisitsWithCityEquivalents(listOf(baseVisit), setOf("TRANSIT_ONLY"), 1994, emptySet()).single()
        assertEquals(sienaCityId.toString(), transit.geoEntityId)
        assertNotNull(transit.displayName)

        // Historical pre-existence suppresses substitution
        val ancientVisit = baseVisit.copy(time = StoryTimeDto(precision = "YEAR", startsOn = "1100-01-01", endsOn = "1100-12-31"))
        val ancient = engine.enrichVisitsWithCityEquivalents(listOf(ancientVisit), emptySet(), 1100, emptySet()).single()
        assertEquals(sienaCityId.toString(), ancient.geoEntityId)
    }

    private fun seedCityAndUnesco(cityName: String, geoNamesId: String?, attrName: String, unescoRef: String): Pair<UUID, UUID> {
        val existingCity = (if (geoNamesId != null) {
            jdbc.query(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id = ? LIMIT 1",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, geoNamesId
            ).firstOrNull()
        } else null) ?: jdbc.query(
            """SELECT e.id FROM geo_entity e
                 JOIN geo_entity_relationship r ON r.child_geo_entity_id = e.id AND r.parent_geo_entity_id = ?
                WHERE e.entity_type = 'CITY' AND lower(e.canonical_name) = lower(?) LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, italyId, cityName
        ).firstOrNull()

        val cityId = existingCity ?: UUID.randomUUID().also { id ->
            ownedIds += id
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', ?, 'ACTIVE')", id, cityName)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')", UUID.randomUUID(), italyId, id)
        }
        if (geoNamesId != null) {
            val hasGn = jdbc.queryForObject(
                "SELECT count(*) FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id = ?",
                Int::class.java, geoNamesId
            ) ?: 0
            if (hasGn == 0) {
                jdbc.update(
                    "INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'GEONAMES', ?)",
                    UUID.randomUUID(), cityId, geoNamesId
                )
            }
        }
        val existingAttraction = jdbc.query(
            "SELECT geo_entity_id FROM place_detail WHERE unesco_ref = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, unescoRef
        ).firstOrNull()
        val attractionId = existingAttraction ?: UUID.randomUUID().also { id ->
            ownedIds += id
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', ?, 'ACTIVE')", id, attrName)
            jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', ?)", id, unescoRef)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST')", UUID.randomUUID(), italyId, id)
        }
        return cityId to attractionId
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_signature_places_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
