package io.tripventory.intelligence.api

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.intelligence.application.CountryHistoryEntry
import io.tripventory.intelligence.application.CountryHistoryStagingService
import io.tripventory.intelligence.infrastructure.jdbc.CountryMatch
import io.tripventory.shared.api.ConfirmCountryHistoryRequestDto
import io.tripventory.shared.api.ConfirmCountryHistoryResponseDto
import io.tripventory.intelligence.application.CountryHistoryProposalView
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryHistoryResultDto
import io.tripventory.shared.api.EditCountryHistoryRequestDto
import io.tripventory.shared.api.StageCountryHistoryRequestDto
import io.tripventory.shared.api.StageCountryHistoryResponseDto
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.DateTimeException
import java.time.LocalDate
import java.util.UUID

/** Bulk country memories staged as proposals (TV-700). Dismiss reuses `DELETE /api/v1/proposals/{id}`. */
@RestController
@RequestMapping("/api/v1/proposals/country-history")
class CountryHistoryController(private val service: CountryHistoryStagingService, private val currentUser: CurrentUserProvider) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun stage(@RequestBody request: StageCountryHistoryRequestDto): StageCountryHistoryResponseDto {
        val entries = request.entries.map {
            CountryHistoryEntry(it.name?.take(120), it.countryId?.let(::uuid), precision(it.precision), date(it.startsOn), date(it.endsOn))
        }
        return StageCountryHistoryResponseDto(service.stage(currentUser.requireUserId(), entries).map {
            CountryHistoryResultDto(it.index, it.status.name, it.proposal?.id?.toString(), it.country?.dto(), it.candidates.map { c -> c.dto() })
        })
    }

    @PutMapping("/{id}")
    fun edit(@PathVariable id: UUID, @RequestBody request: EditCountryHistoryRequestDto) =
        service.edit(currentUser.requireUserId(), id, precision(request.precision), date(request.startsOn), date(request.endsOn)).dto()

    /** The staged country memories awaiting review (the general proposal list leaves them out). */
    @GetMapping
    fun list() = service.listPending(currentUser.requireUserId()).map { it.dto() }

    @PostMapping("/confirm")
    fun confirm(@RequestBody request: ConfirmCountryHistoryRequestDto) =
        ConfirmCountryHistoryResponseDto(service.confirmSelected(currentUser.requireUserId(), request.proposalIds.map(::uuid)).map(UUID::toString))

    private fun CountryHistoryProposalView.dto() =
        CountryHistoryProposalDto(id.toString(), country.dto(), details.precision.name, details.startsOn?.toString(), details.endsOn?.toString())

    private fun CountryMatch.dto() = CountryCandidateDto(id.toString(), name, isoAlpha2)

    private fun uuid(value: String): UUID = try { UUID.fromString(value) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("Invalid id") }

    private fun precision(value: String): VisitDatePrecision =
        try { VisitDatePrecision.valueOf(value) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("Unknown date precision") }

    private fun date(value: String?): LocalDate? =
        value?.let { try { LocalDate.parse(it) } catch (e: DateTimeException) { throw IllegalArgumentException("Use the date format YYYY-MM-DD") } }
}
