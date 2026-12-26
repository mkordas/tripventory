package io.tripventory.shared.api

import io.tripventory.shared.domain.motion.MotionFactSnapshot
import kotlinx.serialization.Serializable

/**
 * Product-owner-only editorial Motion project API models (TV-1267, TV-517, OD-20).
 * Mirror the backend `/api/v1/motion/editorial/projects` contract verbatim.
 */
@Serializable
data class MotionEditorialFactsRequestDto(
    val subjects: Set<String> = emptySet(),
    val locale: String = "en",
)

@Serializable
data class MotionEditorialFactAttributionDto(
    val factId: String,
    val sourceName: String,
    val sourceUrl: String,
    val license: String,
    val credit: String,
    val asOf: String,
    val rightsEvidenceUrl: String,
    val methodology: String,
    val reviewReference: String,
    val rightsNotes: String,
    val methodLabel: String,
)

@Serializable
data class MotionEditorialExcludedFactDto(
    val subject: String,
    val attribute: String,
    val reason: String,
)

@Serializable
data class MotionEditorialFactsResponseDto(
    val snapshot: MotionFactSnapshot,
    val factsHash: String,
    val approvedFactsHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    val attributions: List<MotionEditorialFactAttributionDto> = emptyList(),
    val excluded: List<MotionEditorialExcludedFactDto> = emptyList(),
)

@Serializable
data class CreateEditorialMotionProjectRequestDto(
    val requestId: String,
    val topicRef: String,
    val script: String,
    val factSubjects: Set<String> = emptySet(),
    val approvedFactsHash: String,
)

@Serializable
data class ReviseEditorialMotionProjectRequestDto(
    val expectedRevision: Int,
    val script: String,
    val factSubjects: Set<String> = emptySet(),
    val approvedFactsHash: String,
)

@Serializable
data class ValidateEditorialMotionScriptRequestDto(
    val script: String,
    val factSubjects: Set<String> = emptySet(),
    val approvedFactsHash: String? = null,
)

@Serializable
data class ApproveEditorialMotionRevisionRequestDto(
    val expectedScriptHash: String,
    val approvedFactsHash: String,
)

@Serializable
data class MotionEditorialProjectRevisionDto(
    val projectId: String,
    val topicRef: String,
    val revision: Int,
    val currentRevision: Int,
    val status: MotionRevisionStatus,
    val approved: Boolean,
    val approvedAt: String? = null,
    val createdAt: String,
    val script: String,
    val scriptHash: String,
    val facts: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val factSubjects: List<String> = emptyList(),
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    /** Present only when [status] is [MotionRevisionStatus.CURRENT] and this exact revision is approved. */
    val manifestHash: String? = null,
    /** Re-resolved, hash-pinned credits and rights evidence; empty for stale or superseded revisions. */
    val attributions: List<MotionEditorialFactAttributionDto> = emptyList(),
)

@Serializable
data class MotionEditorialProjectSummaryDto(
    val projectId: String,
    val topicRef: String,
    val currentRevision: Int,
    val approved: Boolean,
    val createdAt: String,
    val updatedAt: String,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
)

@Serializable
data class MotionEditorialProjectsResponseDto(
    val projects: List<MotionEditorialProjectSummaryDto> = emptyList(),
)
