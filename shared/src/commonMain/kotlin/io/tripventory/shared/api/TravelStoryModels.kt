package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Shared Travel Story API contracts (TV-1170, OD-59–OD-64). */

@Serializable
data class StoryCandidatePlaceDto(
    val geoEntityId: String,
    val canonicalName: String,
    val displayName: String,
    val entityType: String,
    val countryName: String? = null,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val isVisibleCity: Boolean = false,
    val similarity: Double = 1.0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** OD-64: destination-equivalent attraction when this candidate is a mapped city. */
    val equivalentAttractionId: String? = null,
    val equivalentAttractionName: String? = null,
    val equivalentAttractionUnescoRef: String? = null,
    val artSlug: String? = null
)

@Serializable
data class StoryTimeDto(
    val precision: String = "UNKNOWN",
    val semantics: String = "UNSPECIFIED",
    val startsOn: String? = null,
    val endsOn: String? = null,
    val season: String? = null,
    val hemisphere: String? = null,
    val decade: Int? = null,
    val ageYears: Int? = null,
    val openEndDirection: String? = null,
    val rawExpression: String? = null,
    val resolutionNote: String? = null,
    val approximate: Boolean = false,
    val needsBirthYear: Boolean = false,
    val inheritedFromJourney: Boolean = false
)

@Serializable
data class StoryVisitDraftDto(
    val clientKey: String,
    val rawMention: String,
    val occurrenceIndex: Int = 0,
    val geoEntityId: String? = null,
    val displayName: String? = null,
    val entityType: String? = null,
    val countryName: String? = null,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val isVisibleCity: Boolean = false,
    val time: StoryTimeDto = StoryTimeDto(),
    val candidates: List<StoryCandidatePlaceDto> = emptyList(),
    val needsResolution: Boolean = false,
    val isRepeatInStory: Boolean = false,
    val alreadyInHistory: Boolean = false,
    val possibleDuplicateOfVisitId: String? = null,
    val included: Boolean = true,
    val groupLabel: String? = null,
    val orderRank: Int? = null,
    val provenanceNote: String? = null,
    val repeatCountHint: String? = null, // "ONCE" | "EXACT:2" | "AT_LEAST:2" | "SEVERAL"
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** OD-64: city-becomes-attraction metadata; one item, never two. */
    val mappedFromCityId: String? = null,
    val mappedFromCityName: String? = null,
    val justTheTown: Boolean = false,
    val notes: String? = null,
    val countrySideIds: List<String> = emptyList(),
    val countrySideCodes: List<String> = emptyList(),
    /** Per-occurrence context/negative evidence preserved across recompute (never global). */
    val sightingContext: String? = null,
    val suppressedReasons: List<String> = emptyList(),
    /** Optional canonical PlaceArt slug when a curated sight vector exists. */
    val artSlug: String? = null
)

@Serializable
data class StoryLegDraftDto(
    val clientKey: String,
    val travelMode: String = "UNKNOWN",
    val direction: String = "UNSPECIFIED", // OUTBOUND | RETURN | INTERNAL | UNSPECIFIED
    val originGeoEntityId: String? = null,
    val originLabel: String? = null,
    val originInferred: Boolean = false,
    val originSource: String = "UNKNOWN", // EXPLICIT | NARRATIVE | SAVED_BASE | INFERRED_BASE | UNKNOWN
    val originReason: String? = null,
    val destinationGeoEntityId: String? = null,
    val destinationLabel: String? = null,
    val destinationInferred: Boolean = false,
    val destinationSource: String = "UNKNOWN",
    val afterMemberGroup: String? = null,
    val beforeMemberGroup: String? = null,
    val orderRank: Int? = null,
    val notes: String? = null,
    val originEditableGuess: Boolean = false,
    val time: StoryTimeDto? = null,
    /** Transitional input from the earlier private-demo format. The backend persists canonical time only. */
    val dates: StoryLegDatesDto? = null,
)

@Serializable
data class StoryLegDatesDto(
    val startsOn: String,
    val endsOn: String? = null,
    val semantics: String = "POINT",
    val approximate: Boolean = false,
)

/** Exact recorded moment from a portable travel file, never inferred from another clock. */
@Serializable
data class StoryPortableFlightMomentDto(
    val localDateTime: String,
    val timeZoneId: String,
    val utcOffset: String,
    val instant: String,
)

/** Dated destination resolution for an explicitly reviewed arrival day absent from a legacy file. */
@Serializable
data class StoryFlightArrivalDateOptionDto(
    val date: String,
    val sourceDestinationCode: String,
    val airportId: String? = null,
    val airportOptions: List<AirportOptionDto> = emptyList(),
)

/** Canonical portable facts; target catalogue IDs/options are review state, not exported wire identity. */
@Serializable
data class StoryPortableFlightFactsDto(
    val scheduledDeparture: StoryPortableFlightMomentDto? = null,
    val scheduledArrival: StoryPortableFlightMomentDto? = null,
    val actualDeparture: StoryPortableFlightMomentDto? = null,
    val actualArrival: StoryPortableFlightMomentDto? = null,
    val actualDestinationCode: String? = null,
    val actualDestinationAirportId: String? = null,
    val actualDestinationOptions: List<AirportOptionDto> = emptyList(),
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val marketingCarrierCode: String? = null,
    val operatingCarrierCode: String? = null,
    val legacyScheduledOnly: Boolean = false,
    val arrivalDateNeedsReview: Boolean = false,
    val arrivalDateOptions: List<StoryFlightArrivalDateOptionDto> = emptyList(),
)

@Serializable
data class StoryFlightDraftDto(
    val clientKey: String,
    val originAirportId: String? = null,
    val destinationAirportId: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val originLabel: String? = null,
    val destinationLabel: String? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val flightNumber: String? = null,
    val timePrecision: String = "EXACT_INSTANT", // EXACT_INSTANT | DATE_ONLY | MONTH | YEAR
    val status: String = "COMPLETED", // COMPLETED | PLANNED
    val yearUnknown: Boolean = false,
    val dayUnknown: Boolean = false,
    val dateUnknown: Boolean = false,
    val knownYear: Int? = null,
    val originOptions: List<AirportOptionDto> = emptyList(),
    val destinationOptions: List<AirportOptionDto> = emptyList(),
    val overlappingActivityIds: List<String> = emptyList(),
    val needsPassengerConfirmation: Boolean = false,
    val passengerNameVerdict: String? = null,
    val included: Boolean = true,
    val notes: String? = null,
    val possibleDuplicateOfFlightId: String? = null,
    val portableFlight: StoryPortableFlightFactsDto? = null,
    val knownMonthDay: String? = null, // MM-DD, never a placeholder year
    val sourceIndex: Int? = null,
)

@Serializable
data class SignaturePlaceSuggestionDto(
    val suggestionKey: String,
    val targetGeoEntityId: String,
    val targetName: String,
    val targetUnescoRef: String? = null,
    val destinationGeoEntityId: String,
    val destinationName: String,
    val destinationCountryCode: String? = null,
    val destinationFlagEmoji: String? = null,
    val visitClientKey: String,
    val journeyClientKey: String,
    val associationClass: String, // DESTINATION_EQUIVALENT | SIGNATURE_LANDMARK | LIKELY
    val preselected: Boolean,
    val selected: Boolean,
    val rejected: Boolean = false,
    val suppressedReason: String? = null,
    val rationale: String,
    val artSlug: String? = null,
    val categoryCode: String? = null,
    val isInWorldSet: Boolean = false,
    val alreadyInHistory: Boolean = false
)

@Serializable
data class StoryJourneyDraftDto(
    val clientKey: String,
    val title: String,
    val time: StoryTimeDto = StoryTimeDto(),
    val orderMode: String = "UNORDERED", // ORDERED | PARTIAL | UNORDERED
    val originGeoEntityId: String? = null,
    val originLabel: String? = null,
    val originSource: String = "UNKNOWN",
    val originReason: String? = null,
    val returnGeoEntityId: String? = null,
    val returnLabel: String? = null,
    val returnSource: String = "UNKNOWN",
    val visits: List<StoryVisitDraftDto> = emptyList(),
    val legs: List<StoryLegDraftDto> = emptyList(),
    val flights: List<StoryFlightDraftDto> = emptyList(),
    val orderEdges: List<StoryOrderEdgeDto> = emptyList(),
    val uncertainties: List<String> = emptyList(),
    val assumptions: List<String> = emptyList(),
    val notes: String? = null,
    val included: Boolean = true,
    val omittedContextNote: String? = null,
    val hasAdditionalUnlistedStops: Boolean = false,
    val originClearedByUser: Boolean = false,
    val originLatitude: Double? = null,
    val originLongitude: Double? = null,
    val returnLatitude: Double? = null,
    val returnLongitude: Double? = null
)

@Serializable
data class StoryOrderEdgeDto(
    val beforeKey: String,
    val afterKey: String
)

@Serializable
data class StoryFollowUpQuestionDto(
    val questionKey: String,
    val kind: String, // BIRTH_YEAR | TRAVEL_BASE
    val prompt: String,
    val reason: String,
    val affectedJourneyKeys: List<String> = emptyList(),
    val skippable: Boolean = true
)

@Serializable
data class StoryAssumptionDto(
    val assumptionKey: String,
    val journeyClientKey: String? = null,
    val kind: String, // INFERRED_BASE | SAVED_BASE | AGE_RESOLUTION | COACH_ORIGIN_GUESS
    val label: String,
    val reason: String,
    val geoEntityId: String? = null,
    val geoEntityName: String? = null,
    val canSaveToContext: Boolean = false,
    val acceptToContext: Boolean = false
)

@Serializable
data class StorySuppressedMentionDto(
    val rawMention: String,
    val reason: String // TRANSIT_ONLY | NEGATED | CANCELLED | HYPOTHETICAL | PLANNED_EXCLUDED | UNMATCHED
)

@Serializable
data class StoryParseRequestDto(
    val text: String,
    val optedIn: Boolean = true,
    val booking: Boolean = false,
    val draftId: String? = null,
    val languageTag: String? = null,
    val hemisphereHint: String? = null,
    val allowPartialDraft: Boolean = false
)

@Serializable
data class StoryMissingFlightDto(
    val clientKey: String,
    val origin: String,
    val destination: String,
    val departureDate: String? = null,
    val journeyClientKey: String? = null,
    val sourceIndex: Int? = null,
    val skipped: Boolean = false,
    val reason: String? = null
)

@Serializable
data class StoryRecomputeRequestDto(
    val journeys: List<StoryJourneyDraftDto>,
    val suggestions: List<SignaturePlaceSuggestionDto> = emptyList(),
    val birthYear: Int? = null,
    val birthDate: String? = null,
    val overrideBaseGeoEntityId: String? = null,
    val overrideBaseLabel: String? = null,
    val skippedQuestionKeys: List<String> = emptyList(),
    val rejectedSuggestionKeys: List<String> = emptyList(),
    val justTheTownKeys: List<String> = emptyList(),
    val clearedOriginJourneyKeys: List<String> = emptyList(),
    val draftId: String? = null,
    val standaloneVisits: List<StoryVisitDraftDto> = emptyList(),
    val standaloneFlights: List<StoryFlightDraftDto> = emptyList(),
    val suppressedMentions: List<StorySuppressedMentionDto> = emptyList(),
    val unresolvedMentions: List<String> = emptyList(),
    val missingFlights: List<StoryMissingFlightDto> = emptyList()
)

@Serializable
data class StoryReconstructionDto(
    val draftId: String? = null,
    val journeys: List<StoryJourneyDraftDto> = emptyList(),
    val standaloneVisits: List<StoryVisitDraftDto> = emptyList(),
    val standaloneFlights: List<StoryFlightDraftDto> = emptyList(),
    val suggestions: List<SignaturePlaceSuggestionDto> = emptyList(),
    val followUpQuestions: List<StoryFollowUpQuestionDto> = emptyList(),
    val assumptions: List<StoryAssumptionDto> = emptyList(),
    val suppressedMentions: List<StorySuppressedMentionDto> = emptyList(),
    val unresolvedMentions: List<String> = emptyList(),
    val newDestinationsCount: Int = 0,
    val totalVisitOccurrences: Int = 0,
    val totalFlightsCount: Int = 0,
    val preselectedSuggestionsCount: Int = 0,
    val alreadyInHistoryCount: Int = 0,
    val inferredBaseSuggestion: InferredBaseDto? = null,
    val aiAvailable: Boolean = true,
    val transcript: String? = null,
    val truncated: Boolean = false,
    val missingFlights: List<StoryMissingFlightDto> = emptyList()
)

@Serializable
data class StoryCommitRequestDto(
    val operationId: String,
    val draftId: String? = null,
    val journeys: List<StoryJourneyDraftDto> = emptyList(),
    val standaloneVisits: List<StoryVisitDraftDto> = emptyList(),
    val standaloneFlights: List<StoryFlightDraftDto> = emptyList(),
    val acceptedSuggestions: List<SignaturePlaceSuggestionDto> = emptyList(),
    val saveInferredBase: InferredBaseDto? = null,
    val passengerNameMatches: Boolean? = null
)

@Serializable
data class StoryCommitResponseDto(
    val operationId: String,
    val createdJourneyIds: List<String> = emptyList(),
    val createdVisitIds: List<String> = emptyList(),
    val createdFlightIds: List<String> = emptyList(),
    val replayed: Boolean = false,
    val reveal: ImportRevealDto? = null,
    val totalVisitsAdded: Int = 0,
    val repeatVisitsAdded: Int = 0,
    val flightsAdded: Int = 0,
    val journeysAdded: Int = 0,
    val timelineUndone: Boolean = false,
)

/** Server-owned, idempotent result of undoing only this Timeline import. */
@Serializable
data class TimelineUndoResultDto(
    val operationId: String,
    val removedVisits: Int,
    val retainedVisits: Int,
    val alreadyAbsentVisits: Int,
    val removedJourneys: Int,
    val retainedJourneys: Int,
)

@Serializable
data class TimelineImportReceiptDto(
    val operationId: String,
    val createdAt: String,
    val visitsAdded: Int,
    val journeysAdded: Int,
    val undo: TimelineUndoResultDto? = null,
)

@Serializable
data class SavedJourneyMemberDto(
    val memberId: String,
    val activityId: String,
    val memberKind: String, // VISIT | FLIGHT | ROAD_TRIP
    val geoEntityId: String? = null,
    val displayName: String,
    val entityType: String? = null,
    val countryName: String? = null,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val time: StoryTimeDto = StoryTimeDto(),
    val orderRank: Int? = null,
    val groupLabel: String? = null,
    val createdByJourney: Boolean = true,
    val rawMention: String? = null,
    val notes: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val isVisibleCity: Boolean = false,
    val artSlug: String? = null,
    val mappedFromCityId: String? = null
)

@Serializable
data class SavedJourneyDto(
    val id: String,
    val activityId: String,
    val title: String,
    val titleIsCustom: Boolean = false,
    val time: StoryTimeDto = StoryTimeDto(),
    val orderMode: String = "UNORDERED",
    val originGeoEntityId: String? = null,
    val originLabel: String? = null,
    val originSource: String = "UNKNOWN",
    val originReason: String? = null,
    val originLatitude: Double? = null,
    val originLongitude: Double? = null,
    val returnGeoEntityId: String? = null,
    val returnLabel: String? = null,
    val returnSource: String = "UNKNOWN",
    val returnLatitude: Double? = null,
    val returnLongitude: Double? = null,
    val notes: String? = null,
    val source: String = "TRAVEL_STORY",
    val rowVersion: Long = 0,
    val members: List<SavedJourneyMemberDto> = emptyList(),
    val legs: List<StoryLegDraftDto> = emptyList(),
    val orderEdges: List<StoryOrderEdgeDto> = emptyList(),
    val countryFlags: List<String> = emptyList(),
    val countryNames: List<String> = emptyList()
)

@Serializable
data class UpdateJourneyRequestDto(
    val rowVersion: Long,
    val title: String? = null,
    val time: StoryTimeDto? = null,
    val orderMode: String? = null,
    val notes: String? = null,
    val clearNotes: Boolean = false,
    val originGeoEntityId: String? = null,
    val originLabel: String? = null,
    val originSource: String? = null,
    val clearOrigin: Boolean = false,
    val returnGeoEntityId: String? = null,
    val returnLabel: String? = null,
    val returnSource: String? = null,
    val clearReturn: Boolean = false,
    val orderEdges: List<StoryOrderEdgeDto> = emptyList(),
    val legs: List<StoryLegDraftDto>? = null,
    val orderedMemberIds: List<String>? = null,
    val removeMemberIds: List<String> = emptyList(),
    val addVisitGeoEntityIds: List<String> = emptyList()
)

// Travel Context (OD-60)
@Serializable
data class TravelBaseDto(
    val id: String? = null,
    val geoEntityId: String,
    val label: String,
    val entityType: String = "TERRITORIAL_UNIT", // CITY | TERRITORIAL_UNIT
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val isCurrent: Boolean = true,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val startPrecision: String = "UNKNOWN",
    val endPrecision: String = "UNKNOWN"
)

@Serializable
data class InferredBaseDto(
    val geoEntityId: String,
    val label: String,
    val entityType: String,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val periodStartYear: Int? = null,
    val periodEndYear: Int? = null,
    val tripCount: Int,
    val reason: String
)

@Serializable
data class TravelContextDto(
    val birthYear: Int? = null,
    val birthDate: String? = null,
    val bases: List<TravelBaseDto> = emptyList(),
    val suggestedBases: List<InferredBaseDto> = emptyList()
)

@Serializable
data class UpdateTravelContextRequestDto(
    val birthYear: Int? = null,
    val birthDate: String? = null,
    val clearBirth: Boolean = false
)

@Serializable
data class DismissInferredBaseRequestDto(
    val geoEntityId: String,
    val periodStartYear: Int? = null,
    val periodEndYear: Int? = null,
    val tripCount: Int = 0
)

// Story Drafts (OD-61)
@Serializable
data class StoryDraftDto(
    val id: String,
    val status: String, // RECORDING | EDITING | PARSED
    val transcript: String = "",
    val totalDurationSeconds: Int = 0,
    val chunkCount: Int = 0,
    val nextChunkIndex: Int = 0,
    val pendingChunksCount: Int = 0,
    val stalePendingChunksCount: Int = 0,
    val completedChunksCount: Int = 0,
    val failedChunksCount: Int = 0,
    val failedChunkIndices: List<Int> = emptyList(),
    val rowVersion: Long = 0,
    val createdAt: String,
    val expiresAt: String,
    val updatedAt: String
)

@Serializable
data class CreateStoryDraftRequestDto(
    val transcript: String = "",
    val optedIn: Boolean = true
)

@Serializable
data class UpdateStoryDraftRequestDto(
    val transcript: String,
    val expectedRowVersion: Long? = null
)

@Serializable
data class FinalizeStoryDraftRequestDto(
    val allowPartial: Boolean = false
)

@Serializable
data class UploadStoryAudioChunkRequestDto(
    val chunkIndex: Int,
    val idempotencyKey: String,
    val mimeType: String,
    val audioBase64: String,
    val durationSeconds: Int,
    val overlapMs: Int = 0,
    val languageHint: String? = null
)

@Serializable
data class UploadStoryAudioChunkResponseDto(
    val draftId: String,
    val chunkIndex: Int,
    val segmentTranscript: String,
    val fullTranscript: String,
    val totalDurationSeconds: Int,
    val audioDeleted: Boolean = true,
    val replayed: Boolean = false,
    val status: String = "COMPLETED", // PENDING | COMPLETED | FAILED
    val nextChunkIndex: Int = 0,
    val pendingChunksCount: Int = 0,
    val failedChunksCount: Int = 0,
    val errorMessage: String? = null,
    // Server transcript revision; nullable for older API response compatibility.
    val rowVersion: Long? = null
)

// OD-64 City-becomes-attraction lookup
@Serializable
data class CityEquivalentDto(
    val cityGeoEntityId: String,
    val cityName: String,
    val attractionGeoEntityId: String,
    val attractionName: String,
    val unescoRef: String? = null,
    val rationale: String = "",
    // The reviewed named experience must already exist on the selected visit date.
    val historicalFromYear: Int? = null
)
