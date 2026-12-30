package io.tripventory.performance

import io.tripventory.backend.TripventoryApplication
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.reveal.ConfirmedChangeDiff
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TV-331 performance measurements for confirmed-change capture on 100-row and 5,000-row imports
 * with 0, 1, and 100+ geography discoveries plus independently expected trophy tiers. Verifies bounded output and exact totals.
 */
@Tag("perf")
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class CommitCaptureQueryBudgetPerformanceTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var csvImports: FlightCsvImportService

    private val userId: UUID = UUID.fromString("33199999-0000-4000-8000-000000000001")
    private val openFlightsHeader = "Date,From,To,Flight_Number,Airline,Distance,Duration"
    private val seededAirports = mutableListOf<UUID>()

    @BeforeEach
    @AfterEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        if (seededAirports.isNotEmpty()) {
            val ids = seededAirports.toTypedArray()
            jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id = ANY(?)", ids)
            jdbc.update("DELETE FROM geo_entity WHERE id = ANY(?)", ids)
            seededAirports.clear()
        }
    }

    private fun millisSince(start: Long): String =
        String.format(Locale.ROOT, "%.1f", (System.nanoTime() - start) / 1_000_000.0)

    private fun seedAirports(iatas: List<String>, countryId: UUID) {
        val start = System.nanoTime()
        val airports = iatas.map { iata -> iata to UUID.randomUUID() }
        // Register every ID before the first write so teardown also removes a partial batch.
        seededAirports.addAll(airports.map { it.second })
        jdbc.batchUpdate(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)",
            airports.map { (iata, id) -> arrayOf<Any>(id, "Perf Airport $iata") }
        )
        jdbc.batchUpdate(
            "INSERT INTO airport_detail(geo_entity_id, current_iata_code, country_geo_entity_id) VALUES (?, ?, ?)",
            airports.map { (iata, id) -> arrayOf<Any>(id, iata, countryId) }
        )
        println("FIXTURE tv331.seed_airports.${iatas.size}=${millisSince(start)}ms")
    }

    private fun stageMeasuredFixture(rows: List<String>, scenario: String): UUID {
        val csv = (listOf(openFlightsHeader) + rows).joinToString("\n")
        val start = System.nanoTime()
        val batchId = csvImports.stagePreview(userId, csv).batchId
        println("FIXTURE tv331.stage.${rows.size}.$scenario=${millisSince(start)}ms")
        return batchId
    }

    @Test
    fun `measure 100 and 5000 row commits with 0, 1 and 100+ geography discoveries and trophy tiers`() {
        val germany = jdbc.queryForObject(
            "SELECT country_geo_entity_id FROM airport_detail WHERE upper(trim(current_iata_code)) = 'FRA' LIMIT 1",
            UUID::class.java,
        )!!
        val oneNewAirport = "ZAA"

        for (rowCount in listOf(100, 5_000)) {
            // Case A: 0 geography discoveries (pre-seed KRK <-> FRA, then import rowCount rows on the same route).
            reset()
            val seedBatch = csvImports.stagePreview(
                userId,
                listOf(openFlightsHeader, "2010-01-01,KRK,FRA,LH1,Lufthansa,900,02:00", "2010-01-02,FRA,KRK,LH2,Lufthansa,900,02:00").joinToString("\n"),
            ).batchId
            csvImports.commitResult(userId, seedBatch)

            val zeroRows = (0 until rowCount).map { i ->
                val date = LocalDate.of(2011, 1, 1).plusDays((i / 2).toLong())
                if (i % 2 == 0) "$date,KRK,FRA,LH${1000 + i},Lufthansa,900,02:00"
                else "$date,FRA,KRK,LH${1000 + i},Lufthansa,900,02:00"
            }
            val zeroBatch = stageMeasuredFixture(zeroRows, "zero_discoveries")
            val zeroStart = System.nanoTime()
            val zeroRes = csvImports.commitResult(userId, zeroBatch)
            val zeroMillis = millisSince(zeroStart)
            assertEquals(rowCount, zeroRes.accepted)
            assertFixtureDiscoveries(zeroRes, ordinaryDiscoveries = 0, rowCount = rowCount, manyAirports = false)
            assertEquals(DiscoveryAttribution.AVAILABLE, zeroRes.attribution)
            println("PERF tv331.commit.$rowCount.zero_discoveries=${zeroMillis}ms accepted=${zeroRes.accepted} total=${zeroRes.totalDiscoveries}")

            // Case B: 1 geography discovery (same KRK <-> FRA history, plus 1 new airport in Germany: ZAA -> 1 new airport, Germany already counted).
            reset()
            seedAirports(listOf(oneNewAirport), germany)
            val seedBatch1 = csvImports.stagePreview(
                userId,
                listOf(openFlightsHeader, "2010-01-01,KRK,FRA,LH1,Lufthansa,900,02:00", "2010-01-02,FRA,KRK,LH2,Lufthansa,900,02:00").joinToString("\n"),
            ).batchId
            csvImports.commitResult(userId, seedBatch1)

            val oneRows = (0 until rowCount).map { i ->
                val date = LocalDate.of(2011, 1, 1).plusDays((i / 2).toLong())
                if (i == 0) "$date,KRK,$oneNewAirport,AF1000,Lufthansa,900,02:00"
                else if (i % 2 == 0) "$date,KRK,FRA,AF${1000 + i},Lufthansa,900,02:00"
                else "$date,FRA,KRK,AF${1000 + i},Lufthansa,900,02:00"
            }
            val oneBatch = stageMeasuredFixture(oneRows, "one_discovery")
            val oneStart = System.nanoTime()
            val oneRes = csvImports.commitResult(userId, oneBatch)
            val oneMillis = millisSince(oneStart)
            assertEquals(rowCount, oneRes.accepted)
            assertFixtureDiscoveries(oneRes, ordinaryDiscoveries = 1, rowCount = rowCount, manyAirports = false)
            assertEquals(1, oneRes.discoveries.count { it.kind == DiscoveryKind.NEW_ENTITY })
            assertEquals(DiscoveryAttribution.AVAILABLE, oneRes.attribution)
            println("PERF tv331.commit.$rowCount.one_discovery=${oneMillis}ms accepted=${oneRes.accepted} total=${oneRes.totalDiscoveries}")

            // Case C: 100+ geography discoveries (fresh user, 60 distinct airport pairs + repeated rows up to rowCount).
            reset()
            val iatas = (0 until 120).map { i ->
                "Z${'A' + (i / 26)}${'A' + (i % 26)}"
            }
            seedAirports(iatas, germany)
            val manyRows = (0 until rowCount).map { i ->
                val date = LocalDate.of(2011, 1, 1).plusDays((i / 2).toLong())
                val pairIdx = i % 60
                val from = iatas[pairIdx * 2]
                val to = iatas[pairIdx * 2 + 1]
                "$date,$from,$to,BA${1000 + i},TestAir,600,01:30"
            }
            val manyBatch = stageMeasuredFixture(manyRows, "many_discoveries")
            val manyStart = System.nanoTime()
            val manyRes = csvImports.commitResult(userId, manyBatch)
            val manyMillis = millisSince(manyStart)
            assertEquals(rowCount, manyRes.accepted)
            assertEquals(ConfirmedChangeDiff.MAX_DISCOVERIES, manyRes.discoveries.size)
            assertFixtureDiscoveries(manyRes, ordinaryDiscoveries = 122, rowCount = rowCount, manyAirports = true)
            assertTrue(manyRes.totalDiscoveries > ConfirmedChangeDiff.MAX_DISCOVERIES)
            assertEquals(DiscoveryAttribution.AVAILABLE, manyRes.attribution)
            println("PERF tv331.commit.$rowCount.many_discoveries=${manyMillis}ms accepted=${manyRes.accepted} returned=${manyRes.discoveries.size} total=${manyRes.totalDiscoveries}")
        }
    }

    /** The fixture's 100/5000 segments cross known pinned v2 thresholds; never waive the exact result. */
    private fun assertFixtureDiscoveries(
        result: ConfirmedChangeDto, ordinaryDiscoveries: Int, rowCount: Int, manyAirports: Boolean,
    ) {
        val tiers = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")
        val expected = buildSet {
            fun tierKeys(family: String, count: Int) = tiers.take(count).forEach { tier ->
                add(family to tier)
            }
            tierKeys("flight_timeline", if (rowCount == 100) 3 else 6)
            tierKeys("flight_calendar", if (rowCount == 100) 1 else 6)
            tierKeys("flight_years", if (rowCount == 100) if (manyAirports) 0 else 1 else 3)
            // KRK–FRA is approximately 801 km: 99–100 measured segments cross 25,000 km,
            // 4,999–5,000 cross 1,609,344 km. The synthetic Zxx airports have no coordinates.
            // Thus neither the single unknown route nor the all-synthetic case earns guessed distance.
            if (!manyAirports) tierKeys("flight_distance", if (rowCount == 100) 1 else 6)
            if (manyAirports) {
                tierKeys("domestic_window", 1) // All synthetic pairs are in the same canonical ISO territory.
                // Fresh Germany-only history first reaches Europe and the 2010s; both row counts stay in that decade.
                // The two pre-seeded cases already crossed these COMMON milestones in 2010.
                tierKeys("continent_eu", 1)
                tierKeys("decades_of_discovery", 1)
                tierKeys("airport_atlas", 3)
                tierKeys("route_odyssey", 3)
            }
        }
        val actual = result.discoveries.filter { it.kind == DiscoveryKind.TROPHY_TIER }
            .map { it.refId to requireNotNull(it.tier) }.toSet()
        assertEquals(expected, actual)
        assertEquals(ordinaryDiscoveries + expected.size, result.totalDiscoveries)
        assertEquals(minOf(ConfirmedChangeDiff.MAX_DISCOVERIES, result.totalDiscoveries), result.discoveries.size)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_import_capture_perf_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
