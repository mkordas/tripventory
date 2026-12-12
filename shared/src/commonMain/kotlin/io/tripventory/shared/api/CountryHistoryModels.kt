package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** One remembered country (TV-700). Name or [countryId]; [precision] is EXACT_DAY, DATE_RANGE, MONTH, YEAR or UNKNOWN. */
@Serializable
data class CountryHistoryEntryDto(
    val name: String? = null,
    /** Set when the user picked one of the candidates of an earlier AMBIGUOUS answer. */
    val countryId: String? = null,
    val precision: String = "UNKNOWN",
    val startsOn: String? = null,
    val endsOn: String? = null
)

@Serializable
data class StageCountryHistoryRequestDto(val entries: List<CountryHistoryEntryDto>)

@Serializable
data class CountryCandidateDto(val id: String, val name: String, val isoAlpha2: String? = null)

/** STAGED, AMBIGUOUS (pick a candidate), UNMATCHED, DUPLICATE or OUTSIDE_LENS (not in the user's chosen country definitions). */
@Serializable
data class CountryHistoryResultDto(
    val index: Int,
    val status: String,
    val proposalId: String? = null,
    val country: CountryCandidateDto? = null,
    val candidates: List<CountryCandidateDto> = emptyList()
)

@Serializable
data class StageCountryHistoryResponseDto(val results: List<CountryHistoryResultDto>)

@Serializable
data class ConfirmCountryHistoryRequestDto(val proposalIds: List<String>)

@Serializable
data class EditCountryHistoryRequestDto(val precision: String, val startsOn: String? = null, val endsOn: String? = null)

@Serializable
data class ConfirmCountryHistoryResponseDto(val visitIds: List<String>)

/** A staged country memory awaiting review; [startsOn]/[endsOn] stay null while [precision] is UNKNOWN. */
@Serializable
data class CountryHistoryProposalDto(
    val id: String,
    val country: CountryCandidateDto,
    val precision: String,
    val startsOn: String? = null,
    val endsOn: String? = null
)
