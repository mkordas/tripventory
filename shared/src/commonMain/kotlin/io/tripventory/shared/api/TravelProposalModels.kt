package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** TV-264: whether the opt-in AI parser is configured on this server. */
@Serializable
data class TravelParserStatusDto(val available: Boolean)

/** [optedIn] must be true for every paste; the text is used once and never stored. */
@Serializable
data class ParseTravelTextRequestDto(val text: String, val optedIn: Boolean, val booking: Boolean = false)

/**
 * A Tier C proposal awaiting review. It changes nothing until confirmed. Place ids are canonical catalogue ids;
 * [startsOn]/[endsOn] are ISO dates; [flightNumber] stays null when the text did not state it.
 */
@Serializable
data class StagedProposalDto(
    val id: String,
    val type: String,
    val source: String,
    val confidence: Double? = null,
    val placeIds: List<String> = emptyList(),
    /** Display labels parallel to [placeIds] (airport code or place name). */
    val placeLabels: List<String> = emptyList(),
    val startsOn: String? = null,
    val endsOn: String? = null,
    val flightNumber: String? = null,
    val hasClockTimes: Boolean = false,
    val needsPassengerNameConfirmation: Boolean = false,
    val overlappingActivityIds: List<String> = emptyList()
)

@Serializable
data class ParseTravelTextResponseDto(val proposals: List<StagedProposalDto> = emptyList(), val skipped: Int = 0)

/** Optional edits replace the proposed values; [passengerNameMatches] is a separate, explicit answer. */
@Serializable
data class ConfirmProposalRequestDto(
    val passengerNameMatches: Boolean? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val flightNumber: String? = null,
    val visitDate: String? = null
)

@Serializable
data class ProposalConfirmedDto(val activityId: String)
