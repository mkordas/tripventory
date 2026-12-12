package io.tripventory.intelligence.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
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
    private val confirmation: ProposalConfirmationService
) {
    @Transactional
    fun stage(userId: UUID, entries: List<CountryHistoryEntry>): List<CountryHistoryResult> {
        require(entries.size in 1..MAX_ENTRIES) { "Send between 1 and $MAX_ENTRIES countries at a time" }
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
    fun edit(userId: UUID, id: UUID, precision: VisitDatePrecision, startsOn: LocalDate?, endsOn: LocalDate?): StagedProposal {
        val current = lockOwn(userId, id)
        val details = current.details as VisitProposal
        val (start, end) = VisitDateRange.normalize(precision, startsOn, endsOn)
        if (countries.hasSameVisit(userId, details.geoEntityId, precision, start, end)) throw ConflictException("This country visit is already in your history")
        proposals.replaceDetails(userId, id, VisitProposal(details.geoEntityId, precision, start, end))
        return lockOwn(userId, id)
    }

    /** Confirms exactly the selected proposals, each through the normal visit command; unselected ones stay staged. */
    @Transactional
    fun confirmSelected(userId: UUID, ids: List<UUID>): List<UUID> {
        val selected = ids.distinct()
        require(selected.size in 1..MAX_ENTRIES) { "Select between 1 and $MAX_ENTRIES countries to add" }
        requireManualMarking(userId)
        selected.forEach { lockOwn(userId, it) }
        return selected.map { confirmation.confirm(userId, it, null) }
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
