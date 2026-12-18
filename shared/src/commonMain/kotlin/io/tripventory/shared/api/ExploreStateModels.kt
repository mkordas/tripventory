package io.tripventory.shared.api

import kotlinx.serialization.Serializable

@Serializable
enum class ExploreEvidenceKind { VISIT, TRIP_STOP, ATTRACTION_ACHIEVEMENT }

@Serializable
enum class ExplorePlaceStatus { GHOST, WANT, INKED, GO_AGAIN }

@Serializable
data class ExploreEvidenceDto(
    val geoEntityId: String,
    val evidenceId: String,
    val kind: ExploreEvidenceKind,
    val datePrecision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
)

@Serializable
data class WantEpisodeDto(
    val episodeId: String,
    val geoEntityId: String,
    val wantedAt: String,
    val closedAt: String? = null,
    val rowVersion: Long = 0,
    val linkedEvidenceId: String? = null,
    val wantedTimeUncertain: Boolean = false,
    val closedTimeUncertain: Boolean = false,
)

@Serializable
data class ExplorePlaceStateDto(
    val geoEntityId: String,
    val status: ExplorePlaceStatus,
    val intentRevision: String,
    val evidenceCount: Int,
    val evidence: List<ExploreEvidenceDto>,
    val currentIntent: WantEpisodeDto? = null,
    val fulfilledBy: ExploreEvidenceDto? = null,
)

@Serializable
data class ExploreStateDto(
    val catalogueEdition: String,
    val revision: String,
    val places: List<ExplorePlaceStateDto>,
)

@Serializable
data class ExploreHistoryEntryDto(
    val evidence: ExploreEvidenceDto? = null,
    val intent: WantEpisodeDto? = null,
    val fulfilledBy: ExploreEvidenceDto? = null,
)

@Serializable
data class ExploreHistoryDto(
    val catalogueEdition: String,
    val revision: String,
    val entries: List<ExploreHistoryEntryDto>,
    val nextOffset: Int? = null,
)

@Serializable
enum class WantAction { SET, CLEAR, LINK, UNLINK, DELETE_HISTORY, UNDO }

@Serializable
data class WantMutationDto(
    val operationId: String,
    val expectedIntentRevision: String,
    val action: WantAction,
    /** History episode for DELETE_HISTORY; original SET/CLEAR operation ID for UNDO. */
    val episodeId: String? = null,
    val evidenceId: String? = null,
    val clientOccurredAt: String? = null,
)

/** Transient owner-only context for an exact local Undo; bound to the returned intent revision. */
@Serializable
data class WantUndoContextDto(
    val createdEpisodeId: String? = null,
    val previous: WantEpisodeDto? = null,
)

/** Authoritative current intent at the acknowledgement revision (including an explicit empty intent). */
@Serializable
data class WantAppliedIntentDto(val geoEntityId: String, val currentIntent: WantEpisodeDto? = null)

@Serializable
data class WantMutationResultDto(
    val intentRevision: String,
    val undoContext: WantUndoContextDto? = null,
    val appliedIntent: WantAppliedIntentDto? = null,
    /** Canonical predecessor closed by this operation, for local history until the next durable GET. */
    val closedIntent: WantEpisodeDto? = null,
)

sealed interface ExploreStateFetch {
    data object NotModified : ExploreStateFetch
    data class Updated(val state: ExploreStateDto) : ExploreStateFetch
}
