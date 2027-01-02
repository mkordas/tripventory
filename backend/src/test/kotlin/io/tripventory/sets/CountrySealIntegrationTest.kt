package io.tripventory.sets

import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.AchievementService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionService
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.sets.application.CountrySealWorldSetSync
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.KeyedAward
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class CountrySealIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var sync: CountrySealWorldSetSync
    @Autowired private lateinit var catalogLoader: WorldSetCatalogLoader
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var footprint: io.tripventory.footprint.application.UserFootprintService
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var achievements: AchievementService
    @Autowired private lateinit var membership: AchievementMembershipSource
    @Autowired private lateinit var memberEvidence: io.tripventory.collections.application.MemberEvidenceService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444349")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        sync.sync()
    }

    private fun countryIdByIso3(iso3: String): UUID =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT geo_entity_id FROM territorial_unit_detail WHERE UPPER(iso_3166_1_alpha3) = UPPER(?)",
                UUID::class.java,
                iso3,
            )
        ) { "Missing territory $iso3" }

    private fun mapKeyId(mapKey: String): UUID =
        checkNotNull(
            jdbc.queryForObject(
                "SELECT geo_entity_id FROM territorial_unit_detail WHERE map_key = ?",
                UUID::class.java,
                mapKey,
            )
        ) { "Missing territory mapKey=$mapKey" }

    private fun cityIn(countryId: UUID, name: String): UUID {
        val cityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?)",
            cityId,
            name,
        )
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'LOCATED_IN', 'TEST_TV349')""",
            UUID.randomUUID(),
            countryId,
            cityId,
        )
        return cityId
    }

    private fun airportIn(countryId: UUID, iata: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)", id, "$iata Test Airport")
        jdbc.update("INSERT INTO airport_detail(geo_entity_id, current_iata_code, country_geo_entity_id) VALUES (?, ?, ?)", id, iata, countryId)
        return id
    }

    private fun visit(entityId: UUID, date: LocalDate): UUID {
        val activityId = UUID.randomUUID()
        val visitId = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activityId, userId)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source)
               VALUES (?, ?, ?, ?, 'EXACT_DAY', ?, ?, 'MANUAL_USER')""",
            visitId,
            userId,
            activityId,
            entityId,
            date,
            date,
        )
        return visitId
    }

    private fun flight(origin: UUID, destination: UUID, depart: Instant, arrive: Instant): UUID {
        val activityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)",
            activityId,
            userId,
            java.sql.Timestamp.from(depart),
            java.sql.Timestamp.from(arrive),
        )
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, flight_status)
               VALUES (?, ?, 'TEST', ?, 'TV349', ?, ?, ?, 'UTC', '+00:00', ?, ?, 'UTC', '+00:00', ?, 'COMPLETED')""",
            activityId,
            userId,
            activityId.toString(),
            origin,
            destination,
            java.sql.Timestamp.from(depart),
            java.sql.Timestamp.from(depart),
            java.sql.Timestamp.from(arrive),
            java.sql.Timestamp.from(arrive),
        )
        return activityId
    }

    private fun assertCollectionCanonicalParity() {
        assertEquals(countries.canonicalVisitedCountryIds(userId),
            countries.canonicalVisitedCountryIdsForCollection(userId, footprint.collectionVisitedProjection(userId)))
    }

    @Test
    fun `collection presence shares counted landing classification without accepting unknown diversions`() {
        val pol = countryIdByIso3("POL")
        val isl = countryIdByIso3("ISL")
        val deu = countryIdByIso3("DEU")
        val nor = countryIdByIso3("NOR")
        val waw = airportIn(pol, "ZWA")
        val kef = airportIn(isl, "ZKE")
        val fra = airportIn(deu, "ZFR")
        val osl = airportIn(nor, "ZOS")
        val t0 = Instant.parse("2024-06-01T10:00:00Z")
        val unknown = flight(waw, fra, t0, t0.plusSeconds(7200))
        jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED' WHERE activity_id = ?", unknown)
        flight(waw, osl, t0.plusSeconds(86400), t0.plusSeconds(93600))
        assertCollectionCanonicalParity()
        val ids = countries.canonicalVisitedCountryIdsForCollection(userId, footprint.collectionVisitedProjection(userId))
        assertTrue(nor in ids)
        assertTrue(isl !in ids)
        assertTrue(deu !in ids)
        jdbc.update("UPDATE flight_activity SET actual_destination_airport_id = ? WHERE activity_id = ?", kef, unknown)
        assertCollectionCanonicalParity()
        val resolved = countries.canonicalVisitedCountryIdsForCollection(userId, footprint.collectionVisitedProjection(userId))
        assertTrue(isl in resolved)
        assertTrue(deu !in resolved)
    }

    @Test
    fun `repeated verified arrivals and unknown diversion resolve distinct countries only`() {
        val pol = countryIdByIso3("POL")
        val isl = countryIdByIso3("ISL")
        val deu = countryIdByIso3("DEU")
        val waw = airportIn(pol, "ZWP")
        val kef = airportIn(isl, "ZKI")
        val fra = airportIn(deu, "ZFD")
        val start = Instant.parse("2024-01-01T10:00:00Z")
        repeat(5) { day ->
            val dep = start.plusSeconds(day.toLong() * 86400)
            flight(waw, kef, dep, dep.plusSeconds(7200))
        }
        val unknownDeparture = start.plusSeconds(6 * 86400)
        val unknown = flight(waw, fra, unknownDeparture, unknownDeparture.plusSeconds(7200))
        jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED' WHERE activity_id = ?", unknown)
        assertCollectionCanonicalParity()
        val projection = footprint.collectionVisitedProjection(userId)
        assertEquals(setOf(unknown.toString()), projection.facts.unknownArrivalFlightIds)
        val visited = countries.canonicalVisitedCountryIdsForCollection(userId, projection)
        assertTrue(isl in visited)
        assertTrue(deu !in visited)
    }

    @Test
    fun `sync publishes all 81 resolved OK country seal system sets`() {
        val seals = collections.list(userId).filter { it.systemCode?.startsWith("COUNTRY_SEAL_") == true }
        assertEquals(81, seals.size)
        val nordics = seals.single { it.systemCode == "COUNTRY_SEAL_NORDICS" }
        assertEquals(5, nordics.memberCount)
        assertEquals(0, nordics.visitedCount)
        assertEquals("SYSTEM_SET", nordics.kind)
        assertEquals("set.COUNTRY_SEAL_NORDICS.name", nordics.nameKey)
    }

    @Test
    fun `same size seal edition changes the summary and atomic member page token`() {
        fun nordics() = collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_NORDICS" }
        val before = nordics()
        val priorToken = checkNotNull(before.editionToken)
        val beforePage = collections.pagedMembers(userId, before.id, "ALL", null, 100)
        assertEquals(priorToken, beforePage.editionToken)
        val published = catalogLoader.catalog.publishedCountrySeals
        val changed = published.map { entry ->
            if (entry.slug == "nordics") entry.copy(memberIso3 = entry.memberIso3.map { if (it == "ISL") "POL" else it })
            else entry
        }
        try {
            sync.sync(changed)
            val after = nordics()
            assertEquals(before.id, after.id)
            assertEquals(before.memberCount, after.memberCount)
            assertTrue(checkNotNull(after.editionToken) > priorToken)
            val page = collections.pagedMembers(userId, after.id, "ALL", null, 100)
            assertEquals(after.editionToken, page.editionToken)
            assertNull(page.nextCursor)
            assertEquals(after.memberCount, page.items.size)
            assertTrue(page.items.any { it.geoEntityId == countryIdByIso3("POL") })
            assertTrue(page.items.none { it.geoEntityId == countryIdByIso3("ISL") })
            assertEquals(after.editionToken, collections.getOne(userId, after.id).editionToken)
        } finally {
            sync.sync()
        }
    }

    @Test
    fun `four of five stays partial on transit while independent visits across years complete and overlap awards once`() {
        val dnk = countryIdByIso3("DNK")
        val nor = countryIdByIso3("NOR")
        val swe = countryIdByIso3("SWE")
        val fin = countryIdByIso3("FIN")
        val isl = countryIdByIso3("ISL")
        val pol = countryIdByIso3("POL")

        visit(cityIn(dnk, "Synthetic Copenhagen"), LocalDate.of(2020, 5, 1))
        visit(cityIn(nor, "Synthetic Oslo"), LocalDate.of(2021, 6, 1))
        visit(cityIn(swe, "Synthetic Stockholm"), LocalDate.of(2022, 7, 1))
        visit(cityIn(fin, "Synthetic Helsinki"), LocalDate.of(2023, 8, 1))

        // Short transit layover in Iceland (1 hour onward flight from same airport) does NOT complete Nordics.
        val waw = airportIn(pol, "XWA")
        val kef = airportIn(isl, "XKE")
        val t0 = Instant.parse("2024-04-01T10:00:00Z")
        flight(waw, kef, t0, t0.plusSeconds(2 * 3600))
        flight(kef, waw, t0.plusSeconds(3 * 3600), t0.plusSeconds(5 * 3600))

        assertCollectionCanonicalParity()
        val before = collections.list(userId)
        assertEquals(3, before.single { it.systemCode == "COUNTRY_SEAL_SCANDINAVIA" }.visitedCount)
        assertEquals(4, before.single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.visitedCount)
        val nordicsId = before.single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.id
        assertEquals(4, collections.getOne(userId, nordicsId).visitedCount)
        assertEquals(4, collections.members(userId, nordicsId).count { it.visited })
        assertEquals(4, collections.progress(userId, listOf(nordicsId)).single().collected)
        assertEquals(false, collections.members(userId, nordicsId).single { it.geoEntityId == isl }.visited)

        val tpPartial = achievements.achievements(userId).totalTp
        assertEquals(
            listOf(KeyedAward("country_seals", "scandinavia", RarityTier.COMMON)),
            membership.resolve(userId).keyedAwards,
        )
        // Visit Iceland independently in a later year -> completes both Scandinavia (COMMON) and Nordics (UNCOMMON).
        val lastVisit = visit(cityIn(isl, "Synthetic Reykjavik"), LocalDate.of(2025, 1, 10))

        assertCollectionCanonicalParity()
        val after = collections.list(userId)
        assertEquals(5, after.single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.visitedCount)
        assertEquals(5, collections.getOne(userId, nordicsId).visitedCount)
        assertEquals(5, collections.members(userId, nordicsId).count { it.visited })
        assertEquals(5, collections.progress(userId, listOf(nordicsId)).single().collected)
        assertEquals(
            listOf(
                KeyedAward("country_seals", "nordics", RarityTier.UNCOMMON),
                KeyedAward("country_seals", "scandinavia", RarityTier.COMMON),
            ),
            membership.resolve(userId).keyedAwards,
        )
        val tpFull = achievements.achievements(userId).totalTp
        // Flight return leg to POL already reached 5 counted countries; completing Nordics adds exactly its UNCOMMON bonus.
        assertEquals(RarityTier.UNCOMMON.trophyBonusTp, tpFull.trophyTp - tpPartial.trophyTp)

        // Personal lens toggles must not alter seal progress or seal TP.
        countries.updateIncludedCategories(
            userId = userId,
            includedCategoryCodes = setOf("DEPENDENT_TERRITORY"),
            countWesternSaharaCityVisits = false,
            acceptLanguage = "en",
            countIntegralOverseasInSovereign = true,
        )
        assertEquals(5, collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.visitedCount)
        assertEquals(
            listOf(
                KeyedAward("country_seals", "nordics", RarityTier.UNCOMMON),
                KeyedAward("country_seals", "scandinavia", RarityTier.COMMON),
            ),
            membership.resolve(userId).keyedAwards,
        )
        assertEquals(
            RarityTier.UNCOMMON.trophyBonusTp + RarityTier.COMMON.trophyBonusTp,
            membership.resolve(userId).keyedAwards.sumOf { it.tier.trophyBonusTp },
        )
        // Restore default lens before checking total trophyTp revoke/restore delta.
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        assertEquals(tpFull.trophyTp, achievements.achievements(userId).totalTp.trophyTp)

        // Deleting the last member's evidence revokes the seal and its TP; restoring re-awards quietly.
        val lastActivityId = jdbc.queryForObject(
            "SELECT activity_id FROM visit_episode WHERE id = ?",
            UUID::class.java,
            lastVisit,
        )
        jdbc.update("UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED' WHERE id = ?", lastActivityId)
        assertEquals(4, collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.visitedCount)
        assertEquals(
            listOf(KeyedAward("country_seals", "scandinavia", RarityTier.COMMON)),
            membership.resolve(userId).keyedAwards,
        )
        assertEquals(tpPartial.trophyTp, achievements.achievements(userId).totalTp.trophyTp)

        jdbc.update("UPDATE activity SET deleted_at = NULL, status = 'COMPLETED' WHERE id = ?", lastActivityId)
        assertEquals(5, collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_NORDICS" }.visitedCount)
        assertEquals(tpFull.trophyTp, achievements.achievements(userId).totalTp.trophyTp)
    }

    @Test
    fun `collection list counts active members once and keeps manual country credit scoped to ordinary lists`() {
        val dnk = countryIdByIso3("DNK")
        visit(dnk, LocalDate.of(2020, 5, 1))
        val owned = collections.create(userId, "Seal scope test", null)
        val otherUserId = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", otherUserId)
        val privateList = collections.create(otherUserId, "Private seal scope test", null)
        try {
            collections.addMember(userId, owned.id, dnk)
            collections.addMember(otherUserId, privateList.id, dnk)
            fun listRows() = collections.list(userId)
            val personal = listRows().single { it.id == owned.id }
            val nordics = listRows().single { it.systemCode == "COUNTRY_SEAL_NORDICS" }
            assertEquals(1, personal.memberCount)
            assertEquals(1, personal.visitedCount)
            assertEquals(0, nordics.visitedCount)
            assertEquals(personal, collections.getOne(userId, owned.id))
            assertEquals(nordics, collections.getOne(userId, nordics.id))
            assertTrue(listRows().none { it.id == privateList.id })
            org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.NotFoundException::class.java) {
                collections.getOne(userId, privateList.id)
            }
            assertEquals(0, collections.getOne(otherUserId, privateList.id).visitedCount)

            countries.setManualMarking(userId, true)
            assertEquals(1, listRows().single { it.id == owned.id }.visitedCount)
            assertEquals(1, listRows().single { it.id == nordics.id }.visitedCount)

            collections.removeMember(userId, owned.id, dnk)
            val empty = listRows().single { it.id == owned.id }
            assertEquals(0, empty.memberCount)
            assertEquals(0, empty.visitedCount)
            assertEquals(empty, collections.getOne(userId, owned.id))
            assertEquals(1, listRows().single { it.id == nordics.id }.visitedCount)
        } finally {
            jdbc.update("DELETE FROM collection_member WHERE collection_id IN (?, ?)", owned.id, privateList.id)
            jdbc.update("DELETE FROM collection WHERE id IN (?, ?)", owned.id, privateList.id)
            jdbc.update("DELETE FROM app_user WHERE id = ?", otherUserId)
        }
    }

    @Test
    fun `grouped collection paths preserve a later eligible country source rather than only the first manual visit`() {
        val dnk = countryIdByIso3("DNK")
        visit(dnk, LocalDate.of(2020, 5, 1))
        val nordics = collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_NORDICS" }
        assertCollectionCanonicalParity()
        assertEquals(0, nordics.visitedCount)
        assertEquals(false, dnk in countries.canonicalVisitedCountryIds(userId))
        assertEquals("NOT_COLLECTED", memberEvidence.explainMembers(userId, listOf(dnk), seal = true)
            .items.single().unavailableReason)
        val imported = visit(dnk, LocalDate.of(2021, 5, 1))
        jdbc.update("UPDATE visit_episode SET source = 'CSV_IMPORT' WHERE id = ?", imported)
        assertCollectionCanonicalParity()
        assertEquals(true, dnk in countries.canonicalVisitedCountryIds(userId))
        assertEquals(1, collections.list(userId).single { it.id == nordics.id }.visitedCount)
        assertEquals(1, collections.getOne(userId, nordics.id).visitedCount)
        assertEquals(1, collections.progress(userId, listOf(nordics.id)).single().collected)
        assertEquals(true, collections.members(userId, nordics.id).single { it.geoEntityId == dnk }.visited)
        val evidence = memberEvidence.explainMembers(userId, listOf(dnk), includeOtherSources = true, seal = true).items.single()
        assertEquals("AVAILABLE", evidence.status)
        assertEquals(imported.toString(), evidence.primary?.sourceId)
        assertEquals(0, evidence.otherSourceCount)
        assertEquals(1, memberEvidence.collectionReceipt(userId, nordics.id).collectedMembers)
    }

    @Test
    fun `constituent replacement maps Scotland to GBR for Britain and Ireland seal`() {
        val scotland = mapKeyId("SCOTLAND")
        val ireland = countryIdByIso3("IRL")
        visit(cityIn(scotland, "Synthetic Edinburgh"), LocalDate.of(2022, 5, 10))
        visit(cityIn(ireland, "Synthetic Dublin"), LocalDate.of(2022, 5, 12))
        val duo = collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_BRITAIN_IRELAND" }
        assertCollectionCanonicalParity()
        assertEquals(2, duo.visitedCount)
        assertEquals(2, duo.memberCount)
    }

    @Test
    fun `two-country seals are excluded from one-away lastMembers shelf`() {
        val aus = countryIdByIso3("AUS")
        val nzl = countryIdByIso3("NZL")
        visit(cityIn(aus, "Synthetic Sydney"), LocalDate.of(2024, 2, 10))

        val australasia = collections.list(userId).single { it.systemCode == "COUNTRY_SEAL_AUSTRALASIA" }
        assertEquals(1, australasia.visitedCount)
        assertEquals(2, australasia.memberCount)

        val rows = collections.lastMembers(userId, "en")
        assertTrue(rows.none { it.geoEntityId == nzl })
    }

    @Test
    fun `withdrawing a seal unpublishes it without deleting recorded user facts`() {
        val dnk = countryIdByIso3("DNK")
        val vId = visit(cityIn(dnk, "Synthetic Aarhus"), LocalDate.of(2023, 3, 1))
        val beforeCount = jdbc.queryForObject(
            """SELECT COUNT(*) FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id
                WHERE v.id = ? AND a.deleted_at IS NULL""",
            Int::class.java,
            vId,
        )
        assertEquals(1, beforeCount)

        val withoutBaltics = catalogLoader.catalog.publishedCountrySeals.filterNot { it.slug == "baltics" }
        sync.sync(withoutBaltics)
        assertNull(collections.list(userId).firstOrNull { it.systemCode == "COUNTRY_SEAL_BALTICS" })

        val afterCount = jdbc.queryForObject(
            """SELECT COUNT(*) FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id
                WHERE v.id = ? AND a.deleted_at IS NULL""",
            Int::class.java,
            vId,
        )
        assertEquals(1, afterCount)

        // Restore catalogue sync for test isolation.
        sync.sync()
        assertNotNull(collections.list(userId).firstOrNull { it.systemCode == "COUNTRY_SEAL_BALTICS" })
        assertTrue(collections.list(userId).count { it.systemCode?.startsWith("COUNTRY_SEAL_") == true } == 81)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun dbProps(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_country_seals_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
