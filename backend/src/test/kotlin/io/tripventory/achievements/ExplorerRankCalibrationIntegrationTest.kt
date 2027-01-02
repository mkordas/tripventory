package io.tripventory.achievements

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementArtworkResolver
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.achievements.application.AchievementService
import io.tripventory.achievements.infrastructure.CompositeAchievementMembership
import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.ExplorerRank
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.math.abs

/**
 * TV-410: verifies the calibrated twenty-stage Edition D (The Atlas Odyssey) proposal against the
 * real seeded PostGIS catalogue, pinned OurAirports slice, production membership resolver, and
 * [AchievementService.achievements] — with zero runtime scoring or feature-flag changes.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExplorerRankCalibrationIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var ourAirports: OurAirportsImportService
    @Autowired private lateinit var achievementService: AchievementService
    @Autowired private lateinit var membership: CompositeAchievementMembership
    @Autowired private lateinit var liveManifest: AchievementManifest
    @Autowired private lateinit var artworkResolver: AchievementArtworkResolver
    private val manifest by lazy {
        AchievementManifest.parse(ClassPathResource("calibration/achievements-v1.json").inputStream.bufferedReader().use { it.readText() })
    }
    private val editionMembership by lazy {
        object : AchievementMembershipSource {
            override fun collectedBySet(userId: UUID) = membership.collectedBySet(userId).filterKeys { it in manifest.setsById }
            override fun tpEntities(userId: UUID) = membership.tpEntities(userId)
            override fun resolvedSets() = membership.resolvedSets().intersect(manifest.setsById.keys)
            override fun resolve(inputs: AchievementInputs): ResolvedMembership {
                val live = membership.resolve(inputs)
                return live.copy(collected = live.collected.filterKeys { it in manifest.setsById }, resolvedSets = resolvedSets())
            }
        }
    }
    private val editionService by lazy { AchievementService(manifest, editionMembership, artworkResolver) }

    private lateinit var calibration: JsonNode
    private lateinit var stages: List<StageSpec>
    private val countryByIso2 = HashMap<String, UUID>()
    private val airportByIata = HashMap<String, UUID>()
    private val airportByIdent = HashMap<String, UUID>()
    private val sightBySlug = HashMap<String, UUID>()
    private val unescoByRef = HashMap<String, UUID>()

    @BeforeAll
    fun seedOurAirportsSliceAndLoadFixtures() {
        // The local FMN fixture must link to the United States without changing
        // the canonical Montserrat territory or its country categories.
        assertEquals("US", jdbc.queryForObject(
            """SELECT t.iso_3166_1_alpha2 FROM airport_detail a
                 JOIN territorial_unit_detail t ON t.geo_entity_id = a.country_geo_entity_id
                WHERE a.current_iata_code = 'FMN'""",
            String::class.java,
        ))
        assertEquals(0, jdbc.queryForObject(
            """SELECT count(*) FROM territorial_unit_detail t
                 JOIN geo_entity_country_category c ON c.geo_entity_id = t.geo_entity_id
                WHERE t.iso_3166_1_alpha2 = 'MS' AND c.category_code = 'UN_MEMBER_STATE'""",
            Int::class.java,
        ))
        // Remove LocalReferenceDataSeeder's synthetic KRK/FRA/CDG/X0Z stubs (null source_ident)
        // so OurAirportsImportService inserts the real canonical airports with Eurostat/ULC passenger figures.
        val syntheticAirports = arrayOf(
            "30000000-0000-4000-8000-000000000001",
            "30000000-0000-4000-8000-000000000002",
            "30000000-0000-4000-8000-000000000003",
            "30000000-0000-4000-8000-000000000004",
        )
        jdbc.update("DELETE FROM geo_entity_identifier WHERE geo_entity_id = ANY(?::uuid[])", syntheticAirports)
        jdbc.update("DELETE FROM geo_entity_geometry WHERE geo_entity_id = ANY(?::uuid[])", syntheticAirports)
        jdbc.update(
            "DELETE FROM geo_entity_relationship WHERE child_geo_entity_id = ANY(?::uuid[]) OR parent_geo_entity_id = ANY(?::uuid[])",
            syntheticAirports, syntheticAirports,
        )
        // The new complete score seed also publishes FRA/CDG under the local stub identities.
        // Remove those fixture-only rows before replacing the stub entities; the real import reconciles scores again.
        jdbc.update("DELETE FROM airport_score WHERE geo_entity_id = ANY(?::uuid[])", syntheticAirports)
        jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id = ANY(?::uuid[])", syntheticAirports)
        jdbc.update("DELETE FROM geo_entity WHERE id = ANY(?::uuid[])", syntheticAirports)

        val airportsCsv = ClassPathResource("calibration/ourairports-calibration-airports.csv")
            .inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        val runwaysCsv = ClassPathResource("calibration/ourairports-calibration-runways.csv")
            .inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        ourAirports.import(airportsCsv)
        ourAirports.importRunways(runwaysCsv)

        val jsonPath = locateFixturesJson()
        calibration = jacksonObjectMapper().readTree(Files.readString(jsonPath))
        val stagesNode = calibration["stages"]
        stages = (0 until stagesNode.size()).map { i ->
            val n = stagesNode[i]
            StageSpec(
                stage = n["stage"].asInt(),
                chapter = n["chapter"].asText(),
                code = n["code"].asText(),
                minTp = n["minTp"].asInt(),
                gapToNext = if (n["gapToNext"].isNull) null else n["gapToNext"].asInt(),
            )
        }

        jdbc.query("SELECT geo_entity_id, upper(iso_3166_1_alpha2) FROM territorial_unit_detail WHERE iso_3166_1_alpha2 IS NOT NULL") { rs ->
            countryByIso2[rs.getString(2)] = rs.getObject(1, UUID::class.java)
        }
        jdbc.query("SELECT geo_entity_id, upper(current_iata_code), upper(source_ident) FROM airport_detail") { rs ->
            val id = rs.getObject(1, UUID::class.java)
            rs.getString(2)?.let { airportByIata[it] = id }
            rs.getString(3)?.let { airportByIdent[it] = id }
        }
        jdbc.query("SELECT DISTINCT slug, geo_entity_id FROM sight_catalog_entry WHERE active = TRUE AND slug IS NOT NULL") { rs ->
            sightBySlug[rs.getString(1)] = rs.getObject(2, UUID::class.java)
        }
        jdbc.query("SELECT unesco_ref, geo_entity_id FROM place_detail WHERE unesco_ref IS NOT NULL") { rs ->
            unescoByRef[rs.getString(1)] = rs.getObject(2, UUID::class.java)
        }
    }

    @Test
    fun `production ExplorerRank enum and feature flag remain unchanged`() {
        assertEquals(6, ExplorerRank.entries.size, "TV-410 must not modify the production ExplorerRank enum")
        assertEquals(false, calibration["explorerRankFlagEnabled"].asBoolean())
        val view = achievementService.achievements(AchievementInputs(countryIds = setOf(countryByIso2.getValue("PL"))))
        assertNull(view.explorerRank, "explorer-rank-enabled must stay false until TV-408 approval and TV-409")
    }

    @Test
    fun `real seeded catalogue census matches calibration artifact`() {
        assertTrue(liveManifest.version >= manifest.version)
        assertEquals(
            manifest.families.map { Triple(it.id, it.titleKey, it.setId) },
            liveManifest.families
                .filter { family -> manifest.families.any { it.id == family.id } }
                .map { Triple(it.id, it.titleKey, it.setId) },
        )
        assertEquals(manifest.sets, liveManifest.sets.filter { it.id in manifest.setsById })
        val census = calibration["catalogueCensus"]
        val resolvedSets = editionMembership.resolvedSets()
        assertEquals(census["manifest"]["totalFamilies"].asInt(), manifest.families.size)
        assertEquals(census["manifest"]["resolvedSetsCount"].asInt(), resolvedSets.size)
        assertEquals(census["manifest"]["resolvedFamiliesCount"].asInt(), manifest.families.count { it.setId in resolvedSets })
        assertEquals(census["manifest"]["unresolvedFamiliesCount"].asInt(), manifest.families.count { it.setId !in resolvedSets })

        val allIso = jdbc.queryForList(
            """SELECT c.geo_entity_id FROM geo_entity_country_category c
                 JOIN geo_entity e ON e.id = c.geo_entity_id
                WHERE c.category_code = 'ISO_3166_1_ENTITY' AND e.lifecycle_status = 'ACTIVE'""",
            UUID::class.java,
        ).filterNotNull().toSet()
        val allUn = jdbc.queryForList(
            """SELECT c.geo_entity_id FROM geo_entity_country_category c
                 JOIN geo_entity e ON e.id = c.geo_entity_id
                WHERE c.category_code = 'UN_MEMBER_STATE' AND e.lifecycle_status = 'ACTIVE'""",
            UUID::class.java,
        ).filterNotNull().toSet()
        val isoView = editionService.achievements(AchievementInputs(countryIds = allIso))
        val unView = editionService.achievements(AchievementInputs(countryIds = allUn))
        assertEquals(census["countries"]["iso249Count"].asInt(), allIso.size)
        assertEquals(census["countries"]["iso249TotalEntityTp"].asInt(), isoView.totalTp.entityTp)
        assertEquals(census["countries"]["un193Count"].asInt(), allUn.size)
        assertEquals(census["countries"]["un193TotalEntityTp"].asInt(), unView.totalTp.entityTp)

        val allAircraft = jdbc.queryForList("SELECT upper(icao_code) FROM aircraft_type", String::class.java).filterNotNull().toSet()
        val acView = editionService.achievements(AchievementInputs(aircraftTypeIds = allAircraft))
        assertEquals(census["aircraft"]["totalScored"].asInt(), allAircraft.size)
        assertEquals(census["aircraft"]["totalEntityTp"].asInt(), acView.totalTp.entityTp)

        val unescoCount = jdbc.queryForObject(
            """SELECT COUNT(*)::int FROM sight_catalog_entry entry
                 JOIN sight_collection sc ON sc.id = entry.collection_id
                WHERE sc.collection_code = 'WORLD_UNESCO' AND entry.active = TRUE""",
            Int::class.java,
        )
        assertEquals(census["sightsAndUnesco"]["unescoTotal"].asInt(), unescoCount)
        val natureCount = jdbc.queryForObject(
            """SELECT COUNT(DISTINCT entry.geo_entity_id)::int FROM sight_catalog_entry entry
                 JOIN sight_collection sc ON sc.id = entry.collection_id
                WHERE sc.collection_code IN ('WORLD_ISLANDS','WORLD_NATIONAL_PARKS','WORLD_PEAKS_VOLCANOES','WORLD_WATERFALLS','WORLD_CAVES','WORLD_DESERTS')
                  AND entry.active = TRUE""",
            Int::class.java,
        )
        assertEquals(census["sightsAndUnesco"]["islandsAndNatureUnion"].asInt(), natureCount)
        assertTrue(natureCount!! < 250, "ISLANDS_AND_NATURE cannot reach MYTHIC (250) with current catalogue")
        val vaultedRows = jdbc.queryForObject(
            "SELECT COUNT(*)::int FROM airport_detail WHERE vaulted_historic_tier IS NOT NULL",
            Int::class.java,
        )
        assertEquals(4, vaultedRows, "All 4 real CLOSED vaulted matches from OurAirports b025de8 should be flagged")
    }

    @Test
    fun `all 42 calibration fixtures match real PostGIS AchievementService resolution`() {
        val fixtures = calibration["fixtures"]
        assertEquals(42, fixtures.size())
        assertEquals(42, fixtures.mapTo(mutableSetOf()) { it["id"].asText() }.size)
        assertEquals((0..20).toSet(), fixtures.mapTo(mutableSetOf()) { it["expected"]["rank"]["stage"].asInt() })

        for (fx in fixtures) {
            val id = fx["id"].asText()
            val inputs = toInputs(fx["inputs"])
            val view = editionService.achievements(inputs)
            val expected = fx["expected"]

            assertEquals(expected["entityTp"].asInt(), view.totalTp.entityTp, "$id entityTp")
            assertEquals(expected["trophyTp"].asInt(), view.totalTp.trophyTp, "$id trophyTp")
            assertEquals(expected["totalTp"].asInt(), view.totalTp.total, "$id totalTp")

            val actualUnlocked = view.families
                .filter { it.resolved && it.highest != null }
                .associate { it.familyId to (it.collected!! to it.highest!!.name) }
            val expectedUnlocked = expected["unlockedFamilies"].properties().associate { (fid, node) ->
                fid to (node["collected"].asInt() to node["highest"].asText())
            }
            assertEquals(expectedUnlocked, actualUnlocked, "$id unlockedFamilies")
            assertEquals(expected["unresolvedFamilyCount"].asInt(), view.families.count { !it.resolved }, "$id unresolvedFamilyCount")

            val rank = rankFor(view.totalTp.total)
            val expRank = expected["rank"]
            assertEquals(expRank["stage"].asInt(), rank.stage, "$id stage")
            if (expRank["code"].isNull) {
                assertNull(rank.code, "$id unranked")
            } else {
                assertEquals(expRank["code"].asText(), rank.code, "$id code")
            }
            assertEquals(expRank["tpToNext"].asInt(), rank.tpToNext, "$id tpToNext")
            if (!expRank["progressPercent"].isNull) {
                assertTrue(abs(expRank["progressPercent"].asDouble() - rank.progressPercent!!) <= 0.1, "$id progressPercent")
            } else {
                assertNull(rank.progressPercent, "$id top-rank progressPercent must be null")
            }

            if (id == "frequent_hub_flyer_transit") {
                val transitCountries = setOf("QA", "AE", "TR", "SG", "HK").mapNotNull { countryByIso2[it] }.toSet()
                assertTrue(inputs.countryIds.none { it in transitCountries }, "Transit hubs must not credit countries")
            }
            if (id == "historical_vaulted_specialist") {
                val vaulted = view.families.first { it.familyId == "vaulted_time_traveller" }
                assertEquals(0, vaulted.collected, "Closed vaulted airports with null current_iata_code currently yield 0 progress")
            }
            if (id == "non_flying_rail_road_explorer" || id == "non_flight_overland_veteran") {
                assertTrue(inputs.airportIds.isEmpty() && inputs.aircraftTypeIds.isEmpty(), "$id must be flight-free")
            }
            if (id == "long_term_broad_collector") {
                assertTrue(view.totalTp.total >= 60_000, "Top-rank witness must clear 60,000 TP")
                assertEquals(20, rank.stage)
                assertEquals("LIVING_ATLAS", rank.code)
                val excludedAircraft = setOf("A225", "BLCF", "A3ST", "A337", "B37M", "MC21", "A400", "AN12", "AN26", "AN32", "DHC5")
                val excludedCountries = setOf("BV", "HM", "IO", "UM", "AQ", "GS", "TF", "KP", "AF", "SO", "SS", "YE", "SY", "LY", "SD", "TD", "CF", "UA", "PS", "EH", "PN")
                assertTrue(inputs.aircraftTypeIds.none { it in excludedAircraft }, "Witness must exclude cargo/military/prototype aircraft")
                val countryCodes = fx["inputs"]["countries"].mapTo(hashSetOf()) { it.asText() }
                assertTrue(countryCodes.none { it in excludedCountries }, "Witness must exclude uninhabited reserves and listed conflict zones")
                assertEquals(0, fx["inputs"]["closedVaultedAirports"].size(), "Witness must not rely on closed vaulted airports")
            }
            if (id == "bulk_import_multi_band_jump") {
                val jump = fx["bulkImport"]
                assertTrue(jump["crossedBandCount"].asInt() >= 4, "Bulk import must cross multiple bands")
                assertEquals(rank.stage - jump["fromStage"].asInt(), jump["crossedBandCount"].asInt())
            }
        }
    }

    @Test
    fun `calibrated 20-stage table boundaries and dynamic revocation hold`() {
        assertEquals(20, stages.size)
        assertEquals(
            mapOf("Discovery" to 4, "Exploration" to 4, "The Wider World" to 5, "Legends" to 4, "Beyond Legend" to 3),
            stages.groupingBy { it.chapter }.eachCount(),
        )
        assertEquals(20, stages.map { it.code }.toSet().size)
        assertEquals(1, stages.first().minTp)
        for (i in 0 until stages.lastIndex) {
            assertTrue(stages[i].minTp < stages[i + 1].minTp)
            val gap = stages[i + 1].minTp - stages[i].minTp
            assertEquals(gap, stages[i].gapToNext)
            if (i > 0) {
                val previous = stages[i - 1].gapToNext!!
                assertTrue(gap >= previous && gap * 100 <= previous * 145)
            }
        }
        assertNull(stages.last().gapToNext)

        assertNull(rankFor(-1).code)
        assertNull(rankFor(0).code)
        stages.forEachIndexed { idx, s ->
            val before = rankFor(s.minTp - 1)
            val at = rankFor(s.minTp)
            val after = rankFor(s.minTp + 1)
            if (idx == 0) assertNull(before.code) else assertEquals(stages[idx - 1].code, before.code)
            assertTrue(before.progressPercent!! < 100.0)
            assertEquals(1, before.tpToNext)
            assertEquals(s.code, at.code)
            assertEquals(s.code, after.code)
            if (idx < stages.lastIndex) assertEquals(0.0, at.progressPercent) else assertNull(at.progressPercent)
        }
        assertEquals("LIVING_ATLAS", rankFor(Int.MAX_VALUE).code)

        // Dynamic revocation: removing the last UNESCO sight reduces progress within First Steps.
        val witnessNode = calibration["fixtures"].first { it["id"].asText() == "local_road_weekend" }
        val full = toInputs(witnessNode["inputs"])
        val fullTp = editionService.achievements(full).totalTp.total
        val reduced = full.copy(placeIds = full.placeIds.take(1).toSet())
        val reducedTp = editionService.achievements(reduced).totalTp.total
        assertEquals(35, fullTp)
        assertEquals(1, rankFor(fullTp).stage)
        assertEquals(35, reducedTp, "Removing 1 of 2 UNESCO sites still keeps UNESCO tier 1 (threshold 1)")
        val zeroSitesTp = editionService.achievements(full.copy(placeIds = emptySet())).totalTp.total
        assertEquals(10, zeroSitesTp)
        assertEquals(1, rankFor(zeroSitesTp).stage)
    }

    @Test
    fun `first flight return and correction credit only confirmed discoveries`() {
        fun total(id: String): Int {
            val node = calibration["fixtures"].first { it["id"].asText() == id }
            return editionService.achievements(toInputs(node["inputs"])).totalTp.total
        }
        assertEquals(0, total("empty_log"))
        assertEquals(20, total("first_flight_unknown_type"))
        assertEquals(20, total("return_same_airports"))
        assertEquals(30, total("first_type_confirmed"))
        assertEquals(75, total("first_trip_confirmed"))
        assertEquals(105, total("second_trip"))
        assertEquals(1, rankFor(20).stage)
        assertEquals(1, rankFor(75).stage)
        assertEquals(80, rankFor(20).tpToNext)
        assertEquals(2, rankFor(105).stage)
        val second = toInputs(calibration["fixtures"].first { it["id"].asText() == "second_trip" }["inputs"])
        val corrected = editionService.achievements(second.copy(aircraftTypeIds = emptySet())).totalTp.total
        assertEquals(85, corrected)
        assertEquals(1, rankFor(corrected).stage)
    }

    @Test
    fun `sensitivity growth scenarios match calibrated table`() {
        // The bulk import repeats the generalist history and only tests the transition.
        val baseline = calibration["fixtures"].asSequence()
            .filterNot { it["id"].asText() == "bulk_import_multi_band_jump" }
            .associate { it["id"].asText() to it["expected"]["totalTp"].asInt() }
        val growth = calibration["sensitivity"]["tpGrowth"]
        listOf("-50%", "-25%", "-10%", "+10%", "+25%", "+50%").forEach { key ->
            val pct = key.trimStart('+').trimEnd('%').toInt()
            assertEquals(baseline.size, growth[key].size(), "$key row count")
            assertEquals(baseline.keys, growth[key].mapTo(mutableSetOf()) { it["id"].asText() }, "$key profile IDs")
            growth[key].forEach { row ->
                val id = row["id"].asText()
                val base = baseline.getValue(id)
                assertEquals(base, row["baseTp"].asInt(), "$key $id baseTp")
                val expectedNew = (base * (100 + pct) + 50) / 100
                assertEquals(expectedNew, row["newTp"].asInt(), "$key $id newTp")
                assertEquals(rankFor(expectedNew).stage, row["newStage"].asInt(), "$key $id newStage")
            }
        }
    }

    private fun toInputs(node: JsonNode): AchievementInputs {
        val countries = node["countries"].mapTo(linkedSetOf()) { countryByIso2.getValue(it.asText()) }
        val airports = node["airports"].mapTo(linkedSetOf()) { airportByIata.getValue(it.asText()) }
        node["closedVaultedAirports"].forEach { airports += airportByIdent.getValue(it.asText()) }
        val aircraft = node["aircraft"].mapTo(linkedSetOf()) { it.asText() }
        val places = linkedSetOf<UUID>()
        node["sightSlugs"].forEach { places += sightBySlug.getValue(it.asText()) }
        node["unescoRefs"].forEach { places += unescoByRef.getValue(it.asText()) }
        return AchievementInputs(countryIds = countries, airportIds = airports, aircraftTypeIds = aircraft, placeIds = places)
    }

    private fun rankFor(totalTp: Int): RankOutcome {
        if (totalTp <= 0) return RankOutcome(0, null, stages.first().minTp - totalTp.coerceAtLeast(0), 0.0)
        val idx = stages.indexOfLast { totalTp >= it.minTp }
        val cur = stages[idx]
        if (idx == stages.lastIndex) return RankOutcome(cur.stage, cur.code, 0, null)
        val next = stages[idx + 1]
        val width = next.minTp - cur.minTp
        val pct = (((totalTp - cur.minTp) * 1000L + width / 2) / width).coerceAtMost(999L) / 10.0
        return RankOutcome(cur.stage, cur.code, next.minTp - totalTp, pct)
    }

    private fun locateFixturesJson(): Path {
        val rel = Path.of("docs/product/explorer-rank-calibration-fixtures.json")
        return listOf(rel, Path.of("..").resolve(rel))
            .firstOrNull { Files.exists(it) }
            ?: error("Could not locate $rel from ${Path.of("").toAbsolutePath()}")
    }

    private data class StageSpec(val stage: Int, val chapter: String, val code: String, val minTp: Int, val gapToNext: Int?)
    private data class RankOutcome(val stage: Int, val code: String?, val tpToNext: Int, val progressPercent: Double?)

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_rank_calibration_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
