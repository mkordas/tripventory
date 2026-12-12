package io.tripventory.imports

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightImportViews
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Compact batch views and paged row reads for flight imports (`TV-326`). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class FlightImportViewsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var imports: FlightCsvImportService
    @Autowired private lateinit var views: FlightImportViews

    private val userId: UUID = UUID.fromString("78787878-7878-4787-8787-787878787878")
    private val otherUserId: UUID = UUID.fromString("79797979-7979-4797-8797-797979797979")
    private val header =
        "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"

    @BeforeEach
    fun reset() {
        listOf(userId, otherUserId).forEach { id ->
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
            jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
        }
    }

    // Row numbers are source-file line numbers: the header is line 1, so data rows start at 2.
    private fun csv(rowCount: Int): String {
        val rows = (1..rowCount).map { n ->
            // January/February keep the +01:00 offsets valid for both Warsaw and Berlin.
            val date = if (n <= 28) "2024-01-%02d".format(n) else "2024-02-%02d".format(n - 28)
            "FR%03d,KRK,FRA,${date}T08:00,Europe/Warsaw,+01:00,${date}T09:40,Europe/Berlin,+01:00".format(n)
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    @Test
    fun `compact preview returns counts and no rows or original text`() {
        val staged = imports.stagePreview(userId, csv(3))
        val compact = views.compact(userId, staged.batchId, staged.reused)

        assertEquals(3, compact.totalRows)
        assertEquals(3, compact.countsByState.values.sum())
        assertEquals("NATIVE", compact.sourceSchema)
        assertEquals(false, compact.reused)
    }

    @Test
    fun `rows page by row number with cursor and state filter`() {
        val batchId = imports.stagePreview(userId, csv(45)).batchId

        val first = views.rows(userId, batchId, state = null, cursor = null, limit = null)
        assertEquals(30, first.rows.size)
        assertEquals(2, first.rows.first().rowNumber)
        assertNotNull(first.nextCursor)

        val second = views.rows(userId, batchId, state = null, cursor = first.nextCursor, limit = null)
        assertEquals(15, second.rows.size)
        assertNull(second.nextCursor)
        assertEquals(32, second.rows.first().rowNumber)

        val capped = views.rows(userId, batchId, state = null, cursor = null, limit = 100)
        assertEquals(45, capped.rows.size)

        val readyOnly = views.rows(userId, batchId, state = "READY", cursor = null, limit = 100)
        assertEquals(readyOnly.rows.size, readyOnly.rows.count { it.state == "READY" })

        assertFailsWith<IllegalArgumentException> { views.rows(userId, batchId, state = null, cursor = null, limit = 101) }
        assertFailsWith<IllegalArgumentException> { views.rows(userId, batchId, state = "NOPE", cursor = null, limit = null) }
    }

    @Test
    fun `rows of another account are not found`() {
        val batchId = imports.stagePreview(userId, csv(2)).batchId
        assertFailsWith<NotFoundException> { views.rows(otherUserId, batchId, null, null, null) }
        assertFailsWith<NotFoundException> { views.compact(otherUserId, batchId) }
    }

    @Test
    fun `a never-reviewed ready row can be skipped and then reselected`() {
        val batchId = imports.stagePreview(userId, csv(2)).batchId
        val before = views.rows(userId, batchId, "READY", null, 100).rows.single { it.rowNumber == 2 }
        assertEquals(false, before.reviewed)

        imports.applyReview(userId, batchId, listOf(CsvReviewDecision(2, keep = false)))
        val skipped = views.rows(userId, batchId, "SKIPPED", null, 100).rows.single()
        assertEquals(2, skipped.rowNumber)
        assertTrue(skipped.reviewed)
        assertTrue(skipped.rowVersion > before.rowVersion)

        imports.applyReview(userId, batchId, listOf(CsvReviewDecision(2, keep = true)))
        assertEquals("READY", views.rows(userId, batchId, "READY", null, 100).rows.single { it.rowNumber == 2 }.state)
    }

    @Test
    fun `commit returns a compact view and committed rows expose the created flight`() {
        val batchId = imports.stagePreview(userId, csv(2)).batchId
        imports.applyCommit(userId, batchId)

        val compact = views.compact(userId, batchId)
        assertEquals("COMMITTED", compact.status)
        assertEquals(2, compact.countsByState["COMMITTED"])

        val committed = views.rows(userId, batchId, "COMMITTED", null, 100).rows
        assertEquals(2, committed.size)
        committed.forEach { row ->
            assertNotNull(row.activityId)
            assertNotNull(row.flightStatus)
            assertTrue(row.rowVersion > 0)
        }

        // A repeated commit transitions nothing and keeps the same flights.
        val repeatedIds = committed.map { it.activityId }
        imports.applyCommit(userId, batchId)
        assertEquals(repeatedIds, views.rows(userId, batchId, "COMMITTED", null, 100).rows.map { it.activityId })
    }

    @Test
    fun `a committed row cannot be resurrected by a stale decision`() {
        val batchId = imports.stagePreview(userId, csv(1)).batchId
        imports.applyCommit(userId, batchId)

        assertFailsWith<ConflictException> {
            imports.applyReview(userId, batchId, listOf(CsvReviewDecision(2, keep = true)))
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_import_views_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
