package io.tripventory.intelligence

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.intelligence.application.CountryMemoryCommand
import io.tripventory.intelligence.application.MemoryDate
import io.tripventory.intelligence.application.ReviewedMemory
import io.tripventory.sync.application.SyncMutationCommand
import io.tripventory.sync.application.SyncMutationService
import io.tripventory.intelligence.application.CountryHistoryEntry
import io.tripventory.intelligence.application.CountryHistoryStagingService
import io.tripventory.intelligence.application.CountryHistoryStatus
import io.tripventory.intelligence.application.ProposalVerificationService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.AfterEach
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class CountryHistoryProposalIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var service: CountryHistoryStagingService
    @Autowired private lateinit var proposals: ProposalVerificationService

    @Autowired private lateinit var sync: SyncMutationService

    private val user = UUID.randomUUID()
    private val other = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        for (id in listOf(user, other)) jdbc.update("INSERT INTO app_user(id) VALUES (?)", id)
        allowManualMarking(user, true)
    }

    @AfterEach
    fun cleanUp() {
        for (id in listOf(user, other)) {
            jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", id)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", id)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM app_user WHERE id = ?", id)
        }
    }

    @Test
    fun `offline confirmation retries once and respects opt in and stale review`() {
        val date = MemoryDate(VisitDatePrecision.UNKNOWN)
        val local = ReviewedMemory(mapKey = "POL", date = date)
        val command = SyncMutationCommand(UUID.randomUUID(), "COUNTRY_MEMORY",
            countryMemory = CountryMemoryCommand("CONFIRM", listOf(local)))
        assertFailsWith<ConflictException> { sync.apply(other, command) }
        sync.apply(other, SyncMutationCommand(UUID.randomUUID(), "COUNTRY_MANUAL_MARKING", manualMarking = true))
        assertEquals(sync.apply(other, command), sync.apply(other, command))
        assertEquals(1, count("visit_episode", other))
        val row = service.stage(user, listOf(CountryHistoryEntry("Poland"))).single()
        val remote = ReviewedMemory(row.proposal!!.id, row.country!!.id, date = date)
        val year = MemoryDate(VisitDatePrecision.YEAR, LocalDate.parse("2019-01-01"), LocalDate.parse("2019-12-31"))
        sync.apply(user, command.copy(clientMutationId = UUID.randomUUID(),
            countryMemory = CountryMemoryCommand("EDIT", listOf(remote), year)))
        assertFailsWith<ConflictException> {
            sync.apply(user, command.copy(countryMemory = CountryMemoryCommand("CONFIRM", listOf(remote))))
        }
        assertEquals(0, count("visit_episode", user))
        sync.apply(user, command.copy(clientMutationId = UUID.randomUUID(),
            countryMemory = CountryMemoryCommand("DISMISS", listOf(remote.copy(date = year)))))
        assertEquals(0, service.listPending(user).size)
    }

    @Test
    fun `staging writes only proposals and keeps unknown precision undated`() {
        val results = service.stage(user, listOf(CountryHistoryEntry("Poland"), CountryHistoryEntry("PL")))
        assertEquals(CountryHistoryStatus.STAGED, results[0].status)
        assertEquals(CountryHistoryStatus.DUPLICATE, results[1].status)
        val staged = assertNotNull(results[0].proposal)
        assertEquals(1, proposals.listForReview(user).size)
        assertEquals(0, count("visit_episode", user))
        assertEquals(0, count("activity", user))
        assertNull((staged.details as io.tripventory.intelligence.application.VisitProposal).startsOn)
    }

    @Test
    fun `Congo is ambiguous until a candidate is picked and nothing is staged for it`() {
        val first = service.stage(user, listOf(CountryHistoryEntry("Congo"))).single()
        assertEquals(CountryHistoryStatus.AMBIGUOUS, first.status)
        assertEquals(0, proposals.listForReview(user).size)
        assertEquals(true, first.candidates.size >= 2)
        val picked = service.stage(user, listOf(CountryHistoryEntry(countryId = first.candidates.first().id))).single()
        assertEquals(CountryHistoryStatus.STAGED, picked.status)
    }

    @Test
    fun `unknown names and fabricated dates are rejected without writes`() {
        assertEquals(CountryHistoryStatus.UNMATCHED, service.stage(user, listOf(CountryHistoryEntry("Atlantis"))).single().status)
        assertFailsWith<IllegalArgumentException> {
            service.stage(user, listOf(CountryHistoryEntry("Poland"), CountryHistoryEntry("France", precision = VisitDatePrecision.UNKNOWN, startsOn = LocalDate.parse("2020-01-01"))))
        }
        assertEquals(0, proposals.listForReview(user).size)
    }

    @Test
    fun `manual marking opt-in is required to stage or confirm`() {
        allowManualMarking(user, false)
        assertFailsWith<ConflictException> { service.stage(user, listOf(CountryHistoryEntry("Poland"))) }
    }

    @Test
    fun `edit changes precision, confirm adds only selected proposals, dismiss drops the rest`() {
        val results = service.stage(user, listOf(CountryHistoryEntry("Poland"), CountryHistoryEntry("France")))
        val poland = assertNotNull(results[0].proposal).id
        val france = assertNotNull(results[1].proposal).id
        service.edit(user, poland, VisitDatePrecision.YEAR, LocalDate.parse("2019-01-01"), LocalDate.parse("2019-12-31"))
        assertEquals(1, service.confirmSelected(user, listOf(poland)).size)
        assertEquals(1, count("visit_episode", user))
        assertEquals(listOf(france), proposals.listForReview(user).map { it.proposal.id })
        proposals.dismiss(user, france)
        assertEquals(0, proposals.listForReview(user).size)
        // Confirmed once: the same remembered visit is now a duplicate.
        val again = service.stage(user, listOf(CountryHistoryEntry("Poland", precision = VisitDatePrecision.YEAR, startsOn = LocalDate.parse("2019-01-01"), endsOn = LocalDate.parse("2019-12-31"))))
        assertEquals(CountryHistoryStatus.DUPLICATE, again.single().status)
    }

    @Test
    fun `proposals are private to their owner`() {
        allowManualMarking(other, true)
        val id = assertNotNull(service.stage(user, listOf(CountryHistoryEntry("Poland"))).single().proposal).id
        assertFailsWith<NotFoundException> { service.confirmSelected(other, listOf(id)) }
        assertFailsWith<NotFoundException> { service.edit(other, id, VisitDatePrecision.UNKNOWN, null, null) }
    }

    @Test
    fun `countries outside the chosen definitions are not staged`() {
        jdbc.update("INSERT INTO user_country_category_preference(user_id, category_code, included) VALUES (?, 'UN_MEMBER_STATE', FALSE)", user)
        val result = service.stage(user, listOf(CountryHistoryEntry("Poland"))).single()
        assertEquals(CountryHistoryStatus.OUTSIDE_LENS, result.status)
        assertEquals(0, proposals.listForReview(user).size)
    }

    @Test
    fun `edit cannot collide with another suggestion and an unknown memory is covered by a visit`() {
        fun year(y: Int) = CountryHistoryEntry("Poland", precision = VisitDatePrecision.YEAR, startsOn = LocalDate.of(y, 1, 1), endsOn = LocalDate.of(y, 12, 31))
        val results = service.stage(user, listOf(year(2019), year(2020)))
        val second = assertNotNull(results[1].proposal).id
        assertFailsWith<ConflictException> { service.edit(user, second, VisitDatePrecision.YEAR, LocalDate.of(2019, 1, 1), LocalDate.of(2019, 12, 31)) }
        service.confirmSelected(user, listOf(assertNotNull(results[0].proposal).id))
        assertEquals(CountryHistoryStatus.DUPLICATE, service.stage(user, listOf(CountryHistoryEntry("Poland"))).single().status)
    }

    @Test
    fun `a foreign or non country-history proposal rolls the whole confirmation back`() {
        val mine = assertNotNull(service.stage(user, listOf(CountryHistoryEntry("Poland"))).single().proposal).id
        allowManualMarking(other, true)
        val theirs = assertNotNull(service.stage(other, listOf(CountryHistoryEntry("France"))).single().proposal).id
        assertFailsWith<NotFoundException> { service.confirmSelected(user, listOf(mine, theirs)) }
        assertEquals(0, count("visit_episode", user))
        assertEquals(1, proposals.listForReview(user).size)
    }

    private fun allowManualMarking(id: UUID, value: Boolean) {
        jdbc.update(
            """INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking) VALUES (?, ?)
               ON CONFLICT (user_id) DO UPDATE SET allow_manual_country_marking = EXCLUDED.allow_manual_country_marking""".trimIndent(), id, value
        )
    }

    private fun count(table: String, owner: UUID): Int = assertNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, owner))

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_country_history_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
