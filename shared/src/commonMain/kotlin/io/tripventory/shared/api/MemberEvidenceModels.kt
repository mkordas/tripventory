package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Batch request for owner-scoped evidence explaining visible collected members (`POST /api/v1/collections/evidence`, TV-334). */
@Serializable
data class MemberEvidenceRequestDto(
    val geoEntityIds: List<String>,
    val includeOtherSources: Boolean = false,
    val seal: Boolean = false,
)

/** One entity hop along the read-time provenance path (e.g. attraction -> city -> country, or airport -> country). */
@Serializable
data class EvidencePathStepDto(
    val entityId: String,
    val entityType: String,
    val name: String,
)

/** Navigation target for the originating private record behind a collected member. */
@Serializable
data class EvidenceTargetDto(
    /** `FLIGHT`, `TRIP`, `VISIT`, or `ATTRACTION_CHECKLIST`. */
    val kind: String,
    /** Primary record ID (flightId, tripId, visitId, or confirmationId). */
    val id: String,
    /** Canonical entity ID to open for `VISIT` or `ATTRACTION_CHECKLIST`. */
    val entityId: String? = null,
    /** TV-238 criterion slug when [kind] is `ATTRACTION_CHECKLIST`. */
    val checklistSlug: String? = null,
)

/** One resolved private evidence reason for a collected member (owner-only, never public). */
@Serializable
data class EvidenceReasonDto(
    /** `FLIGHT`, `TRIP_STOP`, `DIRECT_VISIT`, or `ATTRACTION_ACHIEVEMENT`. */
    val sourceKind: String,
    val sourceId: String,
    val title: String,
    val subtitle: String? = null,
    /** Authority behind the credit (e.g. `USER_FLIGHT`, `LANDING_OVERRIDE`, `COMPLETED_TRIP`, `USER_VISIT`, `ACHIEVEMENT_CONFIRMATION`). */
    val authority: String,
    /** Supported date/time precision (`TIMED`, `EXACT_DAY`, `DATE_ONLY`, `DATE_RANGE`, `MONTH`, `YEAR`, `UNDATED`). */
    val precision: String,
    val occurredOn: String? = null,
    val endedOn: String? = null,
    /** Airport endpoint role (`ARRIVAL_STAY`, `GROUND_VISIT`, `ARRIVAL_TRANSIT`, `DEPARTURE`) when applicable. */
    val airportRole: String? = null,
    val path: List<EvidencePathStepDto> = emptyList(),
    val target: EvidenceTargetDto,
)

/** Evidence resolution outcome for one requested member; incomplete chains are explicitly `UNAVAILABLE`. */
@Serializable
data class MemberEvidenceItemDto(
    val geoEntityId: String,
    /** `AVAILABLE` or `UNAVAILABLE`. */
    val status: String,
    /** `NOT_COLLECTED`, `INCOMPLETE_CHAIN`, or `SOURCE_UNAVAILABLE` when [status] is `UNAVAILABLE`. */
    val unavailableReason: String? = null,
    val primary: EvidenceReasonDto? = null,
    val otherSourceCount: Int = 0,
    val otherSources: List<EvidenceReasonDto> = emptyList(),
)

@Serializable
data class MemberEvidenceBatchResponseDto(
    val items: List<MemberEvidenceItemDto> = emptyList(),
)

@Serializable
data class ReceiptMemberDto(
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val path: List<EvidencePathStepDto> = emptyList(),
)

/** One shared originating source and the collected set members it explains in a completed-set receipt. */
@Serializable
data class ReceiptGroupDto(
    val source: EvidenceReasonDto,
    val members: List<ReceiptMemberDto> = emptyList(),
)

@Serializable
data class UnavailableReceiptMemberDto(
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val reason: String,
)

/** Paged owner-only receipt for a completed collection (`GET /api/v1/collections/{collectionId}/receipt`, TV-334). */
@Serializable
data class CollectionReceiptPageDto(
    val collectionId: String,
    val completed: Boolean,
    val totalMembers: Int,
    val collectedMembers: Int,
    val editionToken: Long,
    val groups: List<ReceiptGroupDto> = emptyList(),
    val unavailableMembers: List<UnavailableReceiptMemberDto> = emptyList(),
    val nextCursor: String? = null,
)
