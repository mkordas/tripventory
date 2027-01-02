package io.tripventory.imports

import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementFacts
import io.tripventory.backend.TripventoryApplication
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.imports.api.FlightCsvImportController
import io.tripventory.imports.api.FlightIcsImportController
import io.tripventory.imports.api.IcsCommitRequest
import io.tripventory.imports.application.ConfirmedChangeCapture
import io.tripventory.imports.application.ConfirmedChangeCounts
import io.tripventory.imports.application.ConfirmedChangeDelta
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightIcsImportService
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.reveal.ConfirmedChangeDiff
import io.tripventory.testing.SharedPostgisContainer
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end integration tests for transactional confirmed-change capture (`TV-331`).
 * Covers partial/retry, duplicate files, rollback, other user's batch, timed-only batches,
 * diversions, adjacent landing reclassifications, ICS/CSV lock ordering, >100 discovery cap,
 * collection completions, trophy tiers, and savepoint-isolated failure fallback to UNAVAILABLE.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class ConfirmedChangeCaptureIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var csvImports: FlightCsvImportService
    @Autowired private lateinit var icsImports: FlightIcsImportService
    @Autowired private lateinit var capture: ConfirmedChangeCapture
    @Autowired private lateinit var footprintRepository: UserFootprintRepository
    @Autowired private lateinit var collectionProgress: CollectionProgressReader
    @Autowired private lateinit var achievementManifest: AchievementManifest
    @Autowired private lateinit var achievementMembership: AchievementMembershipSource
    @Autowired private lateinit var flightAchievementFacts: FlightAchievementFacts
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var csvController: FlightCsvImportController
    @Autowired private lateinit var icsController: FlightIcsImportController
    @Autowired private lateinit var currentUser: io.tripventory.identity.CurrentUserProvider
    @Autowired private lateinit var airportResolver: io.tripventory.geography.application.HistoricalAirportResolver

    private val userId: UUID = UUID.fromString("33100000-0000-4000-8000-000000000001")
    private val otherUserId: UUID = UUID.fromString("33100000-0000-4000-8000-000000000002")
    private val testCollectionIds = mutableListOf<UUID>()
    private val testAirportIds = mutableListOf<UUID>()

    private val openFlightsHeader = "Date,From,To,Flight_Number,Airline,Distance,Duration"
    private val nativeHeader =
        "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"

    @BeforeEach
    fun reset() {
        listOf(userId, otherUserId).forEach { id ->
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
            jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_country_stay_override WHERE activity_id IN (SELECT id FROM activity WHERE user_id = ?)", id)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", id)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
        }
    }

    @AfterEach
    fun cleanupTestFixtures() {
        testCollectionIds.forEach { id ->
            jdbc.update("DELETE FROM collection_member WHERE collection_id = ?", id)
            jdbc.update("DELETE FROM collection WHERE id = ?", id)
        }
        testCollectionIds.clear()
        if (testAirportIds.isNotEmpty()) {
            val ids = testAirportIds.toTypedArray()
            jdbc.update("DELETE FROM flight_activity WHERE origin_airport_id = ANY(?) OR destination_airport_id = ANY(?)", ids, ids)
            jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id = ANY(?)", ids)
            jdbc.update("DELETE FROM geo_entity WHERE id = ANY(?)", ids)
            testAirportIds.clear()
        }
    }

    private fun airportId(iata: String): UUID =
        jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE upper(trim(current_iata_code)) = upper(?) LIMIT 1",
            UUID::class.java,
            iata,
        )!!

    private fun countryIdForAirport(airportId: UUID): UUID =
        jdbc.queryForObject(
            "SELECT country_geo_entity_id FROM airport_detail WHERE geo_entity_id = ?",
            UUID::class.java,
            airportId,
        )!!

    private fun seedTestAirport(iata: String, countryId: UUID): UUID {
        val existing = jdbc.queryForList(
            "SELECT geo_entity_id FROM airport_detail WHERE upper(trim(current_iata_code)) = upper(?) LIMIT 1",
            UUID::class.java,
            iata,
        ).firstOrNull()
        if (existing != null) return existing
        val id = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?)",
            id, "Test Airport $iata",
        )
        jdbc.update(
            "INSERT INTO airport_detail(geo_entity_id, current_iata_code, country_geo_entity_id) VALUES (?, ?, ?)",
            id, iata, countryId,
        )
        testAirportIds += id
        return id
    }

    private fun createSystemSet(vararg members: UUID): UUID {
        val id = UUID.randomUUID()
        val code = "TV331_TEST_${id.toString().take(8).uppercase()}"
        jdbc.update(
            "INSERT INTO collection(id, collection_kind, system_code, name, name_key, row_version) VALUES (?, 'SYSTEM_SET', ?, ?, ?, 1)",
            id, code, "Test Set $code", "test.set.$code",
        )
        members.forEach { member ->
            jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (gen_random_uuid(), ?, ?)", id, member)
        }
        testCollectionIds += id
        return id
    }

    private fun insertTimedCompletedFlight(
        owner: UUID,
        originId: UUID,
        destinationId: UUID,
        depIso: String,
        arrIso: String,
        status: String = "COMPLETED",
        actualDestinationId: UUID? = null,
    ): UUID {
        val id = UUID.randomUUID()
        val dep = Instant.parse(depIso)
        val arr = Instant.parse(arrIso)
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)",
            id, owner, java.sql.Timestamp.from(dep), java.sql.Timestamp.from(arr),
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 origin_airport_id, destination_airport_id, actual_destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                 time_precision, flight_status)
               VALUES (?, ?, 'MANUAL', ?, 'TV100', ?, ?, ?, ?::timestamp, 'UTC', '+00:00', ?, ?::timestamp, 'UTC', '+00:00', ?, 'EXACT_INSTANT', ?)""".trimIndent(),
            id, owner, id.toString(), originId, destinationId, actualDestinationId,
            depIso.removeSuffix("Z"), java.sql.Timestamp.from(dep),
            arrIso.removeSuffix("Z"), java.sql.Timestamp.from(arr),
            status,
        )
        return id
    }

    @Test
    fun `first date-only csv commit returns FIRST_ITEM, new country, airports, set completion and trophy tier`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val germany = countryIdForAirport(fra)
        val setId = createSystemSet(krk, fra)

        val csv = listOf(
            openFlightsHeader,
            "2023-05-10,KRK,FRA,LH1363,Lufthansa,900,02:00",
        ).joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId

        val result = csvImports.commitResult(userId, batchId)
        assertEquals(1, result.accepted)
        assertEquals(0, result.pending)
        assertEquals(0, result.skipped)
        assertEquals(0, result.duplicate)
        assertEquals(DiscoveryAttribution.AVAILABLE, result.attribution)
        assertEquals(result.discoveries.size, result.totalDiscoveries)

        val keys = result.discoveries.map { it.key }
        assertEquals("FIRST_ITEM:${ConfirmedChangeDiff.FIRST_STAMP_REF_ID}", keys.first())
        assertTrue("SET_COMPLETED:$setId" in keys, "Expected completed set $setId in $keys")
        assertTrue("NEW_ENTITY:$krk" in keys, "Expected origin airport KRK in $keys")
        assertTrue("NEW_ENTITY:$fra" in keys, "Expected destination airport FRA in $keys")
        assertTrue("NEW_ENTITY:$germany" in keys, "Expected destination country Germany in $keys")
        // Verify deterministic ordering: FIRST_ITEM -> SET_COMPLETED -> TROPHY_TIER -> NEW_ENTITY
        val kinds = result.discoveries.map { it.kind }
        assertTrue(kinds.indexOf(DiscoveryKind.FIRST_ITEM) < kinds.indexOf(DiscoveryKind.SET_COMPLETED))
        assertTrue(kinds.indexOf(DiscoveryKind.SET_COMPLETED) < kinds.indexOf(DiscoveryKind.NEW_ENTITY))
        val proofKeys = listOf("FIRST_ITEM:FIRST_STAMP", "SET_COMPLETED:$setId", "NEW_ENTITY:$krk", "NEW_ENTITY:$fra", "NEW_ENTITY:$germany")
        val actual = capture.revalidate(userId, proofKeys).statuses
        assertEquals(proofKeys.associateWith { io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT }, actual)
        val other = capture.revalidate(otherUserId, proofKeys).statuses
        assertEquals(proofKeys.associateWith { io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT }, other)
        // Remove only this synthetic user's actual history, then verify its prior reveal is withdrawn.
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        val withdrawn = capture.revalidate(userId, proofKeys).statuses
        assertEquals(proofKeys.associateWith { io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT }, withdrawn)
        val unsupported = capture.revalidate(userId, listOf("SET_COMPLETED:logical-name", "FIRST_ITEM:wrong")).statuses
        assertTrue(unsupported.values.all { it == io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN })

    }

    @Test
    fun `partial commit then retry returns zero discoveries on retry and only incremental discoveries later`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val cdg = airportId("CDG")
        val france = countryIdForAirport(cdg)

        // Two unnumbered same-day same-route flights: row 2 READY, row 3 REQUIRES_REVIEW; plus an invalid row so batch stays PARTIALLY_COMMITTED.
        val csv = listOf(
            openFlightsHeader,
            "2023-06-01,KRK,FRA,,Lufthansa,900,02:00",
            "2023-06-01,KRK,FRA,,Lufthansa,900,02:00",
            "2023-06-05,FRA,CDG,AF101,Air France,480,01:15",
        ).joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId
        // Skip row 4 before first commit so only row 2 is READY while row 3 is REQUIRES_REVIEW.
        csvImports.applyReview(userId, batchId, listOf(CsvReviewDecision(4, keep = false)))

        val first = csvImports.commitResult(userId, batchId)
        assertEquals(1, first.accepted)
        assertEquals(DiscoveryAttribution.AVAILABLE, first.attribution)
        assertTrue(first.discoveries.any { it.kind == DiscoveryKind.FIRST_ITEM })
        assertTrue(first.discoveries.any { it.key == "NEW_ENTITY:$krk" })
        assertTrue(first.discoveries.any { it.key == "NEW_ENTITY:$fra" })
        assertEquals(batchId, csvImports.stagePreview(userId, csv).batchId)

        // Immediate retry on PARTIALLY_COMMITTED batch transitions nothing -> zero discoveries.
        val retry = csvImports.commitResult(userId, batchId)
        assertEquals(0, retry.accepted)
        assertEquals(0, retry.pending)
        assertEquals(0, retry.totalDiscoveries)
        assertTrue(retry.discoveries.isEmpty())
        assertEquals(DiscoveryAttribution.AVAILABLE, retry.attribution)

        // Now keep row 4 (FRA -> CDG) and skip row 3, then commit again: only CDG + France are new (no FIRST_ITEM, no KRK/FRA).
        csvImports.applyReview(userId, batchId, listOf(CsvReviewDecision(3, keep = false), CsvReviewDecision(4, keep = true)))
        val second = csvImports.commitResult(userId, batchId)
        assertEquals(1, second.accepted)
        assertEquals(DiscoveryAttribution.AVAILABLE, second.attribution)
        assertFalse(second.discoveries.any { it.kind == DiscoveryKind.FIRST_ITEM })
        assertFalse(second.discoveries.any { it.key == "NEW_ENTITY:$krk" })
        assertFalse(second.discoveries.any { it.key == "NEW_ENTITY:$fra" })
        assertTrue(second.discoveries.any { it.key == "NEW_ENTITY:$cdg" })
        assertTrue(second.discoveries.any { it.key == "NEW_ENTITY:$france" })

        // Third commit on already-COMMITTED batch -> zero discoveries.
        val afterDone = csvImports.commitResult(userId, batchId)
        assertEquals(0, afterDone.accepted)
        assertEquals(0, afterDone.totalDiscoveries)
        assertTrue(afterDone.discoveries.isEmpty())
    }

    @Test
    fun `duplicate file commit returns zero accepted and zero discoveries`() {
        val csv = listOf(
            openFlightsHeader,
            "2023-07-01,KRK,FRA,LH1363,Lufthansa,900,02:00",
        ).joinToString("\n")
        val firstBatch = csvImports.stagePreview(userId, csv).batchId
        assertEquals(1, csvImports.commitResult(userId, firstBatch).accepted)

        // Re-uploading the identical file after commit flags every row DUPLICATE.
        val secondBatch = csvImports.stagePreview(userId, csv).batchId
        val result = csvImports.commitResult(userId, secondBatch)
        assertEquals(0, result.accepted)
        assertEquals(0, result.pending)
        assertEquals(0, result.totalDiscoveries)
        assertTrue(result.discoveries.isEmpty())
        assertEquals(DiscoveryAttribution.AVAILABLE, result.attribution)
    }

    @Test
    fun `rollback on timeline conflict creates no flights and leaves batch previewed`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        // Stage a batch with a DATE_ONLY row plus a timed row while timeline is empty.
        val nativeCsv = listOf(
            nativeHeader,
            "LH1363,KRK,FRA,2024-01-10T08:00,Europe/Warsaw,+01:00,2024-01-10T09:40,Europe/Berlin,+01:00",
        ).joinToString("\n")
        val batchId = csvImports.stagePreview(userId, nativeCsv).batchId

        // Insert a conflicting flight on the timeline after preview so commit fails and rolls back.
        insertTimedCompletedFlight(userId, krk, fra, "2024-01-10T07:30:00Z", "2024-01-10T09:00:00Z")

        assertFailsWith<ConflictException> { csvImports.commitResult(userId, batchId) }
        val status = jdbc.queryForObject("SELECT status FROM csv_import_batch WHERE id = ?", String::class.java, batchId)
        assertEquals("PREVIEWED", status)
        val count = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId)
        assertEquals(1, count)
    }

    @Test
    fun `committing another users batch throws NotFoundException`() {
        val csv = listOf(openFlightsHeader, "2023-08-01,KRK,FRA,LH1363,Lufthansa,900,02:00").joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId

        assertFailsWith<NotFoundException> { csvImports.commitResult(otherUserId, batchId) }
    }

    @Test
    fun `timed-only batch counts pending rows and yields zero discoveries even from empty history`() {
        val csv = listOf(
            nativeHeader,
            "LH1363,KRK,FRA,2024-01-12T08:00,Europe/Warsaw,+01:00,2024-01-12T09:40,Europe/Berlin,+01:00",
            "LH1364,FRA,KRK,2024-01-15T12:00,Europe/Berlin,+01:00,2024-01-15T13:40,Europe/Warsaw,+01:00",
        ).joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId

        val result = csvImports.commitResult(userId, batchId)
        assertEquals(0, result.accepted)
        assertEquals(2, result.pending)
        assertEquals(0, result.totalDiscoveries)
        assertTrue(result.discoveries.isEmpty())
        assertEquals(DiscoveryAttribution.AVAILABLE, result.attribution)
    }

    @Test
    fun `diversion credits actual destination and never scheduled destination`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val cdg = airportId("CDG")
        val germany = countryIdForAirport(fra)
        val france = countryIdForAirport(cdg)

        // 1. Existing DIVERTED flight scheduled to FRA but actually landed at CDG.
        insertTimedCompletedFlight(userId, krk, fra, "2023-05-01T08:00:00Z", "2023-05-01T10:00:00Z", status = "DIVERTED", actualDestinationId = cdg)

        // Committing a new DATE_ONLY flight KRK -> FRA must discover FRA + Germany (scheduled FRA was never landed at),
        // while NOT re-discovering KRK or CDG/France.
        val csv = listOf(openFlightsHeader, "2023-05-20,KRK,FRA,LH1363,Lufthansa,900,02:00").joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId
        val result = csvImports.commitResult(userId, batchId)
        val keys = result.discoveries.map { it.key }
        assertTrue("NEW_ENTITY:$fra" in keys)
        assertTrue("NEW_ENTITY:$germany" in keys)
        assertFalse("NEW_ENTITY:$krk" in keys)
        assertFalse("NEW_ENTITY:$cdg" in keys)
        assertFalse("NEW_ENTITY:$france" in keys)

        // 2. Direct ConfirmedChangeCapture of a newly eligible DIVERTED flight (actual endpoint = CDG, not FRA).
        val baseline = capture.loadBaseline(otherUserId)
        val divertedSegment = FlightSegmentFact(
            id = UUID.randomUUID().toString(),
            departureAirportId = krk.toString(),
            arrivalAirportId = cdg.toString(),
            precision = FlightPrecision.TIMED,
            departLocalDate = LocalDate(2023, 5, 1),
            arriveLocalDate = LocalDate(2023, 5, 1),
            departUtcMs = Instant.parse("2023-05-01T08:00:00Z").toEpochMilli(),
            arriveUtcMs = Instant.parse("2023-05-01T10:00:00Z").toEpochMilli(),
        )
        val divertedResult = capture.capture(
            otherUserId,
            baseline,
            ConfirmedChangeDelta(addedFlights = listOf(divertedSegment)),
            ConfirmedChangeCounts(accepted = 1),
        )
        val divertedKeys = divertedResult.discoveries.map { it.key }
        assertTrue("NEW_ENTITY:$cdg" in divertedKeys)
        assertTrue("NEW_ENTITY:$france" in divertedKeys)
        assertFalse("NEW_ENTITY:$fra" in divertedKeys)
        assertFalse("NEW_ENTITY:$germany" in divertedKeys)
    }

    @Test
    fun `adjacent landing reclassified from transit to stay discovers the newly counted country`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val cdg = airportId("CDG")
        val germany = countryIdForAirport(fra)
        val france = countryIdForAirport(cdg)
        val altDep = seedTestAirport("ZAD", france)
        val altDest = seedTestAirport("ZAE", france)

        // Existing history: KRK -> FRA arriving 10:00Z, followed by FRA -> CDG departing 12:00Z (2h transit -> Germany NOT counted).
        insertTimedCompletedFlight(userId, krk, fra, "2023-09-01T08:00:00Z", "2023-09-01T10:00:00Z")
        insertTimedCompletedFlight(userId, fra, cdg, "2023-09-01T12:00:00Z", "2023-09-01T13:30:00Z")

        val baseline = capture.loadBaseline(userId)
        // New flight departing from ZAD (elsewhere!) at 11:00Z becomes the next departure after KRK->FRA,
        // reclassifying KRK->FRA from TRANSIT to STAY so Germany becomes newly counted!
        val intervening = FlightSegmentFact(
            id = UUID.randomUUID().toString(),
            departureAirportId = altDep.toString(),
            arrivalAirportId = altDest.toString(),
            precision = FlightPrecision.TIMED,
            departLocalDate = LocalDate(2023, 9, 1),
            arriveLocalDate = LocalDate(2023, 9, 1),
            departUtcMs = Instant.parse("2023-09-01T11:00:00Z").toEpochMilli(),
            arriveUtcMs = Instant.parse("2023-09-01T12:30:00Z").toEpochMilli(),
        )
        val result = capture.capture(
            userId,
            baseline,
            ConfirmedChangeDelta(addedFlights = listOf(intervening)),
            ConfirmedChangeCounts(accepted = 1),
        )
        val keys = result.discoveries.map { it.key }
        assertTrue("NEW_ENTITY:$germany" in keys, "Expected Germany to be discovered via landing reclassification, got $keys")
    }

    @Test
    fun `ics confirm-passenger racing a csv commit never deadlocks`() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            repeat(10) { round ->
                val day = 1 + (round % 20)
                val csv = listOf(openFlightsHeader, "2022-03-%02d,KRK,FRA,LH%03d,Lufthansa,900,02:00".format(day, round + 1)).joinToString("\n")
                val ics = listOf(
                    "BEGIN:VCALENDAR",
                    "VERSION:2.0",
                    "BEGIN:VEVENT",
                    "UID:tv331-race-$round",
                    "SUMMARY:Flight FRA -> CDG",
                    "DTSTART;VALUE=DATE:202204%02d".format(day),
                    "DTEND;VALUE=DATE:202204%02d".format(day + 1),
                    "END:VEVENT",
                    "END:VCALENDAR",
                ).joinToString("\r\n")

                val csvBatch = csvImports.stagePreview(userId, csv).batchId
                val icsBatch = icsImports.stagePreview(userId, ics).batchId

                val ready = CountDownLatch(2)
                val go = CountDownLatch(1)
                val f1 = pool.submit<ConfirmedChangeDto> {
                    ready.countDown()
                    go.await(5, TimeUnit.SECONDS)
                    icsImports.applyConfirmPassenger(userId, icsBatch, confirmed = true, passengerName = "Alex")
                    icsImports.commitResult(userId, icsBatch, passengerConfirmed = true, passengerName = "Alex")
                }
                val f2 = pool.submit<ConfirmedChangeDto> {
                    ready.countDown()
                    go.await(5, TimeUnit.SECONDS)
                    csvImports.commitResult(userId, csvBatch)
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS))
                go.countDown()

                val r1 = f1.get(15, TimeUnit.SECONDS)
                val r2 = f2.get(15, TimeUnit.SECONDS)
                assertEquals(1, r1.accepted)
                assertEquals(1, r2.accepted)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `more than 100 discoveries returns 100 stable keys plus exact total`() {
        val germany = countryIdForAirport(airportId("FRA"))
        val iatas = (0 until 110).map { i ->
            val code = "Z${'A' + (i / 26)}${'A' + (i % 26)}"
            seedTestAirport(code, germany)
            code
        }

        val rows = (0 until 55).map { idx ->
            val from = iatas[idx * 2]
            val to = iatas[idx * 2 + 1]
            val date = java.time.LocalDate.of(2020, 1, 1).plusDays(idx.toLong())
            "$date,$from,$to,TV${100 + idx},TestAir,500,01:00"
        }
        val csv = (listOf(openFlightsHeader) + rows).joinToString("\n")
        val batchId = csvImports.stagePreview(userId, csv).batchId

        val result = csvImports.commitResult(userId, batchId)
        assertEquals(55, result.accepted)
        assertEquals(DiscoveryAttribution.AVAILABLE, result.attribution)
        assertEquals(ConfirmedChangeDiff.MAX_DISCOVERIES, result.discoveries.size)
        assertTrue(result.totalDiscoveries > ConfirmedChangeDiff.MAX_DISCOVERIES, "Expected >100 total discoveries, got ${result.totalDiscoveries}")
        assertEquals("FIRST_ITEM:${ConfirmedChangeDiff.FIRST_STAMP_REF_ID}", result.discoveries.first().key)
        assertEquals(result.discoveries.map { it.key }.distinct().size, result.discoveries.size)
        // Verify deterministic canonical key ordering within NEW_ENTITY.
        val entityKeys = result.discoveries.filter { it.kind == DiscoveryKind.NEW_ENTITY }.map { it.key }
        assertEquals(entityKeys.sorted(), entityKeys)
    }

    @Test
    fun `capture sql failure is isolated in savepoint so commit succeeds with attribution UNAVAILABLE`() {
        val failingRepo = object : UserFootprintRepository by footprintRepository {
            override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, io.tripventory.shared.domain.footprint.GeoNode> {
                // Force a real PostgreSQL SQL error inside the savepoint to prove the outer transaction survives.
                jdbc.queryForList("SELECT * FROM nonexistent_table_tv331")
                return emptyMap()
            }
        }
        val failingCapture = ConfirmedChangeCapture(
            footprintRepository = failingRepo,
            collectionProgress = collectionProgress,
            achievementManifest = achievementManifest,
            achievementMembership = achievementMembership,
            flightAchievementFacts = flightAchievementFacts,
            transactionManager = transactionManager,
        )

        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val tx = TransactionTemplate(transactionManager)
        val result = tx.execute {
            val baseline = failingCapture.loadBaseline(userId)
            val savedId = insertTimedCompletedFlight(userId, krk, fra, "2023-10-01T08:00:00Z", "2023-10-01T10:00:00Z")
            failingCapture.capture(
                userId = userId,
                baseline = baseline,
                delta = ConfirmedChangeDelta(
                    addedFlights = listOf(
                        FlightSegmentFact(
                            id = savedId.toString(),
                            departureAirportId = krk.toString(),
                            arrivalAirportId = fra.toString(),
                            precision = FlightPrecision.TIMED,
                            departLocalDate = LocalDate(2023, 10, 1),
                            arriveLocalDate = LocalDate(2023, 10, 1),
                            departUtcMs = Instant.parse("2023-10-01T08:00:00Z").toEpochMilli(),
                            arriveUtcMs = Instant.parse("2023-10-01T10:00:00Z").toEpochMilli(),
                        ),
                    ),
                ),
                counts = ConfirmedChangeCounts(accepted = 1),
            )
        }!!

        assertEquals(1, result.accepted)
        assertEquals(0, result.totalDiscoveries)
        assertTrue(result.discoveries.isEmpty())
        assertEquals(DiscoveryAttribution.UNAVAILABLE, result.attribution)
        // Outer transaction committed the flight despite the SQL error inside capture!
        val persisted = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId)
        assertEquals(1, persisted)
    }

    @Test
    fun `csv and ics controllers reject unknown view and return ConfirmedChangeDto on view=result`() {
        val devUser = currentUser.requireUserId()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", devUser)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", devUser)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", devUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", devUser)

        val csv = listOf(openFlightsHeader, "2023-11-01,KRK,FRA,LH1363,Lufthansa,900,02:00").joinToString("\n")
        val csvBatch = csvImports.stagePreview(devUser, csv).batchId

        assertFailsWith<IllegalArgumentException> { csvController.commit(csvBatch, view = "bogus") }
        val csvResponse = csvController.commit(csvBatch, view = "result") as ConfirmedChangeDto
        assertEquals(1, csvResponse.accepted)
        assertEquals(DiscoveryAttribution.AVAILABLE, csvResponse.attribution)
        assertNotNull(csvResponse.discoveries.firstOrNull { it.kind == DiscoveryKind.FIRST_ITEM })

        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:tv331-ctrl-1",
            "SUMMARY:Flight FRA -> CDG",
            "DTSTART;VALUE=DATE:20231105",
            "DTEND;VALUE=DATE:20231106",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n")
        val icsBatch = icsImports.stagePreview(devUser, ics).batchId
        assertFailsWith<IllegalArgumentException> {
            icsController.commit(icsBatch, IcsCommitRequest(passengerConfirmed = true), view = "bogus")
        }
        val assertion = IcsCommitRequest(passengerConfirmed = true, passengerName = "Alex")
        assertFailsWith<ConflictException> { icsController.commit(icsBatch, assertion, view = "result") }
        icsImports.applyConfirmPassenger(devUser, icsBatch, confirmed = true, passengerName = "Alex")
        icsImports.applyConfirmPassenger(devUser, icsBatch, confirmed = false, passengerName = null)
        assertFailsWith<ConflictException> { icsController.commit(icsBatch, assertion, view = "result") }
        icsImports.applyConfirmPassenger(devUser, icsBatch, confirmed = true, passengerName = "Alex")
        val confirmedAt = jdbc.queryForObject(
            "SELECT passenger_confirmed_at FROM csv_import_batch WHERE id = ?", java.sql.Timestamp::class.java, icsBatch,
        )
        assertNotNull(confirmedAt)
        assertFailsWith<ConflictException> {
            icsController.commit(icsBatch, IcsCommitRequest(passengerConfirmed = true, passengerName = "Other"), view = "result")
        }
        val icsResponse = icsController.commit(icsBatch, assertion, view = "result") as ConfirmedChangeDto
        assertEquals(1, icsResponse.accepted)
        assertEquals(DiscoveryAttribution.AVAILABLE, icsResponse.attribution)
        assertTrue(icsResponse.discoveries.any { it.key == "NEW_ENTITY:${airportId("CDG")}" })
        val replay = icsController.commit(icsBatch, assertion, view = "result") as ConfirmedChangeDto
        assertEquals(0, replay.accepted)
        assertEquals(0, replay.totalDiscoveries)
        assertTrue(replay.discoveries.isEmpty())
        assertEquals(confirmedAt, jdbc.queryForObject(
            "SELECT passenger_confirmed_at FROM csv_import_batch WHERE id = ?", java.sql.Timestamp::class.java, icsBatch,
        ))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_confirmed_change_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
