package io.tripventory.intelligence.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.intelligence.infrastructure.jdbc.CountryMatch
import io.tripventory.intelligence.infrastructure.jdbc.JdbcCountryHistoryRepository
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** One remembered country: a name (or a candidate the user already picked) and only the date precision the user really knows. */
data class CountryHistoryEntry(
    val name: String? = null,
    val countryId: UUID? = null,
    val precision: VisitDatePrecision = VisitDatePrecision.UNKNOWN,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null
)

data class CountryHistoryProposalView(val id: UUID, val country: CountryMatch, val details: VisitProposal)

enum class CountryHistoryStatus { STAGED, AMBIGUOUS, UNMATCHED, DUPLICATE, OUTSIDE_LENS }

data class CountryHistoryResult(
    val index: Int,
    val status: CountryHistoryStatus,
    val proposal: StagedProposal? = null,
    val country: CountryMatch? = null,
    val candidates: List<CountryMatch> = emptyList()
)

/**
 * Stages a bounded list of remembered countries as Tier C proposals (TV-700). Staging writes only proposals: no visit, city,
 * airport, flight or date is created or invented. Each proposal becomes a visit only through [confirmSelected].
 */
@Service
class CountryHistoryStagingService(
    private val countries: JdbcCountryHistoryRepository,
    private val proposals: JdbcStagedProposalRepository,
    private val verification: ProposalVerificationService,
    private val confirmation: ProposalConfirmationService,
    private val timelineLock: UserTimelineLock
) {
    @Transactional
    fun stage(userId: UUID, entries: List<CountryHistoryEntry>): List<CountryHistoryResult> {
        require(entries.size in 1..MAX_ENTRIES) { "Send between 1 and $MAX_ENTRIES countries at a time" }
        timelineLock.lock(userId)
        requireManualMarking(userId)
        // Validate every entry before anything is written, so a bad row never leaves a half-staged list.
        val ranges = entries.map { VisitDateRange.normalize(it.precision, it.startsOn, it.endsOn) }
        return entries.mapIndexed { index, entry ->
            val (start, end) = ranges[index]
            val resolved = resolve(userId, entry)
            val match = resolved.country
            when {
                match == null -> CountryHistoryResult(index, resolved.status, candidates = resolved.candidates)
                countries.hasSameVisit(userId, match.id, entry.precision, start, end) || countries.hasSamePending(userId, match.id, entry.precision, start, end) ->
                    CountryHistoryResult(index, CountryHistoryStatus.DUPLICATE, country = match)
                else -> CountryHistoryResult(
                    index, CountryHistoryStatus.STAGED, country = match,
                    proposal = verification.stage(userId, VisitProposal(match.id, entry.precision, start, end), ProposalSource.COUNTRY_HISTORY).proposal
                )
            }
        }
    }

    /** The user corrects the precision/dates of a staged country; unknown stays unknown. */
    @Transactional
    fun edit(userId: UUID, id: UUID, precision: VisitDatePrecision, startsOn: LocalDate?, endsOn: LocalDate?): CountryHistoryProposalView {
        timelineLock.lock(userId)
        requireManualMarking(userId)
        val current = lockOwn(userId, id)
        val details = current.details as VisitProposal
        val (start, end) = VisitDateRange.normalize(precision, startsOn, endsOn)
        if (countries.hasSameVisit(userId, details.geoEntityId, precision, start, end) ||
            countries.hasSamePending(userId, details.geoEntityId, precision, start, end, exceptId = id)
        ) throw ConflictException("This country visit is already in your history or in your suggestions")
        proposals.replaceDetails(userId, id, VisitProposal(details.geoEntityId, precision, start, end))
        return view(userId, lockOwn(userId, id)) ?: throw NotFoundException("Proposal was not found")
    }

    /** Confirms exactly the selected proposals, each through the normal visit command; unselected ones stay staged. */
    @Transactional
    fun confirmSelected(userId: UUID, ids: List<UUID>): List<UUID> {
        val selected = ids.distinct()
        require(selected.size in 1..MAX_ENTRIES) { "Select between 1 and $MAX_ENTRIES countries to add" }
        // Same lock order as every other confirmation (user first, then proposal rows), proposals in a stable order.
        timelineLock.lock(userId)
        requireManualMarking(userId)
        selected.sorted().forEach {
            val details = lockOwn(userId, it).details as VisitProposal
            if (countries.hasSameVisit(userId, details.geoEntityId, details.precision, details.startsOn, details.endsOn)) {
                throw ConflictException("A selected country is already in your history. Dismiss it and try again.")
            }
        }
        return selected.map { confirmation.confirm(userId, it, null) }
    }

    @Transactional(readOnly = true)
    fun listPending(userId: UUID): List<CountryHistoryProposalView> =
        proposals.list(userId).filter { it.source == ProposalSource.COUNTRY_HISTORY }.mapNotNull { view(userId, it) }

    private fun view(userId: UUID, proposal: StagedProposal): CountryHistoryProposalView? {
        val details = proposal.details as? VisitProposal ?: return null
        return CountryHistoryProposalView(proposal.id, countries.findCountry(userId, details.geoEntityId) ?: return null, details)
    }

    private fun lockOwn(userId: UUID, id: UUID): StagedProposal {
        val proposal = proposals.lock(userId, id) ?: throw NotFoundException("Proposal was not found")
        if (proposal.source != ProposalSource.COUNTRY_HISTORY) throw NotFoundException("Proposal was not found")
        return proposal
    }

    private fun requireManualMarking(userId: UUID) {
        if (!countries.manualMarkingAllowed(userId)) {
            throw ConflictException("Turn on marking countries by hand in your profile settings to add remembered countries.")
        }
    }

    private class Resolved(val status: CountryHistoryStatus, val country: CountryMatch? = null, val candidates: List<CountryMatch> = emptyList())

    private fun resolve(userId: UUID, entry: CountryHistoryEntry): Resolved {
        val picked = entry.countryId
        val found = if (picked != null) listOfNotNull(countries.findCountry(userId, picked)) else countries.findCountries(userId, entry.name.orEmpty())
        val inLens = found.filter { it.inLens }
        return when {
            inLens.size == 1 -> Resolved(CountryHistoryStatus.STAGED, inLens.single())
            inLens.size > 1 -> Resolved(CountryHistoryStatus.AMBIGUOUS, candidates = inLens)
            found.isNotEmpty() -> Resolved(CountryHistoryStatus.OUTSIDE_LENS, candidates = found)
            else -> Resolved(CountryHistoryStatus.UNMATCHED)
        }
    }

    companion object {
        const val MAX_ENTRIES = 250
    }
}
