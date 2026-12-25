package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** TV-264: whether the opt-in AI parser is configured on this server. */
@Serializable
data class TravelParserStatusDto(val available: Boolean, val flightLookupAvailable: Boolean = false)

/** [optedIn] must be true for every paste; the text is used once and never stored. */
@Serializable
data class ParseTravelTextRequestDto(
    val text: String = "",
    val optedIn: Boolean,
    val booking: Boolean = false,
    /** A short spoken description (`audio/wav`, base64) instead of or besides [text]; used once, never stored. */
    val audioBase64: String? = null,
    val audioMimeType: String? = null
)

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
    /** Airports of the proposed origin and destination city; the first of each is the proposed one. */
    val originOptions: List<AirportOptionDto> = emptyList(),
    val destinationOptions: List<AirportOptionDto> = emptyList(),
    val hasClockTimes: Boolean = false,
    /** The text gave no year: [startsOn] holds a placeholder year and the user must say which year it was. */
    val yearUnknown: Boolean = false,
    /** Only the month was stated: [ConfirmProposalRequestDto.date] must give the day. */
    val dayUnknown: Boolean = false,
    /** For visits: EXACT_DAY, DATE_RANGE, MONTH, YEAR or UNKNOWN, so the screen shows only what the text stated. */
    val datePrecision: String? = null,
    /** No date was stated: [ConfirmProposalRequestDto.date] must give it. */
    val dateUnknown: Boolean = false,
    /** With dateUnknown: the year the text did state, to prefill the date. */
    val knownYear: Int? = null,
    /** Stated local clock times (HH:mm) while the date is missing, to prefill the time fields. */
    val departureClock: String? = null,
    val arrivalClock: String? = null,
    /** A flight still ahead needs local times before it can be planned. */
    val needsTimes: Boolean = false,
    val needsPassengerNameConfirmation: Boolean = false,
    /** TV-354: MATCH, OTHER_NAME or NO_NAME when the proposal needs a passenger check; names are never returned. */
    val passengerNameVerdict: String? = null,
    val overlappingActivityIds: List<String> = emptyList(),
    /** Reviewed exact city-to-attraction choices keyed by immutable source stop ordinal (zero-based). */
    val cityEquivalents: Map<Int, CityEquivalentDto> = emptyMap(),
    /** Country-only endpoints need an explicit airport choice. */
    val chooseOrigin: Boolean = false,
    val chooseDestination: Boolean = false,
    val travelMode: String? = null,
    /** No place was given for this endpoint. Ask for an airport without assuming a home city. */
    val searchOrigin: Boolean = false,
    val searchDestination: Boolean = false
)

@Serializable
data class ParseTravelTextResponseDto(
    val proposals: List<StagedProposalDto> = emptyList(),
    val skipped: Int = 0,
    /** What could not be matched (places or routes as the text named them), so the user knows what to add by hand. */
    val skippedItems: List<String> = emptyList(),
    /** What the parser heard, for spoken input, so the user can read and correct it. */
    val transcript: String? = null
)

/**
 * Fills what the AI could not know. Everything is optional: a different airport (one of the offered options), local times
 * (`HH:mm`, both or neither) and a flight number. Dates and places the AI read are otherwise accepted as proposed or dismissed.
 */
@Serializable
data class ConfirmProposalRequestDto(
    val passengerNameMatches: Boolean? = null,
    val originAirportId: String? = null,
    val destinationAirportId: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val flightNumber: String? = null,
    /** Required when the proposal has [StagedProposalDto.yearUnknown]. */
    val year: Int? = null,
    /** ISO date, required when the proposal has dayUnknown or dateUnknown. */
    val date: String? = null,
    /** ISO local arrival date of a flight picked from the schedule (TV-298); otherwise the arrival day is inferred from the clocks. */
    val arrivalDate: String? = null,
    /** Explicit selected visit target; omitted by legacy clients, which retain the original city. */
    val visitTargetId: String? = null,
    /** Explicit per-occurrence target IDs; omitted ordinals retain the original route city. */
    val tripStopVisitTargets: Map<Int, String> = emptyMap()
)

/** An airport the user can pick for one end of a proposed flight. */
@Serializable
data class AirportOptionDto(val id: String, val code: String, val name: String, val cityId: String? = null)

@Serializable
data class ProposalConfirmedDto(val activityId: String)
