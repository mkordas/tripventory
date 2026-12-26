package io.tripventory.intelligence.application

import io.tripventory.common.ConflictException
import io.tripventory.common.UserTimelineLock
import io.tripventory.intelligence.infrastructure.jdbc.JdbcCountryHistoryRepository
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

data class MemoryDate(val precision: VisitDatePrecision, val startsOn: LocalDate? = null, val endsOn: LocalDate? = null)
data class ReviewedMemory(val proposalId: UUID? = null, val countryId: UUID? = null, val mapKey: String? = null, val date: MemoryDate)
data class CountryMemoryCommand(
    val action: String,
    val rows: List<ReviewedMemory>,
    val edit: MemoryDate? = null
)

/** Called inside the sync mutation's idempotency transaction. A changed proposal requires a fresh review. */
@Service
class CountryMemorySync(
    private val lock: UserTimelineLock,
    private val countries: JdbcCountryHistoryRepository,
    private val proposals: JdbcStagedProposalRepository,
    private val history: CountryHistoryStagingService,
    private val verification: ProposalVerificationService
) {
    @Transactional
    fun apply(userId: UUID, command: CountryMemoryCommand): Int {
        require(command.rows.size in 1..CountryHistoryStagingService.MAX_ENTRIES)
        lock.lock(userId)
        val ids = command.rows.map { row ->
            val date = row.date
            val id = row.proposalId
            if (id == null) {
                require(command.action == "CONFIRM")
                val country = row.countryId ?: countries.byMapKey(userId, requireNotNull(row.mapKey))?.id
                    ?: throw ConflictException("This country needs another review")
                val entry = CountryHistoryEntry(countryId = country, precision = date.precision,
                    startsOn = date.startsOn, endsOn = date.endsOn)
                history.stage(userId, listOf(entry)).single().proposal?.id
                    ?: throw ConflictException("Check for a duplicate or a change to your country settings")
            } else {
                val current = proposals.lock(userId, id)
                val expected = VisitProposal(requireNotNull(row.countryId), date.precision, date.startsOn, date.endsOn)
                if (current?.source != ProposalSource.COUNTRY_HISTORY || current.details != expected) {
                    throw ConflictException("This country suggestion has changed. Review it again.")
                }
                id
            }
        }
        require(ids.distinct().size == ids.size)
        when (command.action) {
            "CONFIRM" -> history.confirmSelected(userId, ids)
            "EDIT" -> {
                val date = requireNotNull(command.edit)
                history.edit(userId, ids.single(), date.precision, date.startsOn, date.endsOn)
            }
            "DISMISS" -> verification.dismiss(userId, ids.single())
            else -> throw IllegalArgumentException("Invalid country memory action")
        }
        return ids.size
    }
}
