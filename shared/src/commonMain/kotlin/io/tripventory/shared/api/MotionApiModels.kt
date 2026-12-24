package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Owner-only Motion projects (TV-513). A script travels as its JSON text, so the bytes that were hashed are the bytes
 * that are checked. Nothing here carries an owner id, a file path or a title.
 */
@Serializable
data class CreateMotionProjectRequestDto(
    /** Chosen by the client (UUID). Sending the same request again returns the same project. */
    val requestId: String,
    val script: String,
    /** `privacySnapshotHash` of the facts preview the owner confirmed. */
    val approvedFactsHash: String,
)

@Serializable
data class ReviseMotionProjectRequestDto(
    val expectedRevision: Int,
    val script: String,
    val approvedFactsHash: String,
)

@Serializable
data class ValidateMotionScriptRequestDto(val script: String, val approvedFactsHash: String)

@Serializable
data class MotionScriptErrorDto(val path: String, val code: String)

@Serializable
data class MotionScriptValidationDto(
    val valid: Boolean,
    val scriptHash: String? = null,
    val errors: List<MotionScriptErrorDto> = emptyList(),
)

@Serializable
enum class MotionRevisionStatus {
    /** Latest revision, and its facts still match the account. Only this state has a manifest hash. */
    CURRENT,

    /** Travel data, country rules or the catalogue changed. Confirm the new facts and save a new revision. */
    FACTS_CHANGED,

    /**
     * The pinned rules or time-zone policy changed, or the stored script no longer passes the current rules.
     * Confirm the current facts and save a new revision.
     */
    RULES_CHANGED,

    /** A newer revision exists. */
    SUPERSEDED,
}

@Serializable
data class MotionProjectRevisionDto(
    val projectId: String,
    val revision: Int,
    val currentRevision: Int,
    val status: MotionRevisionStatus,
    val createdAt: String,
    val script: String,
    val scriptHash: String,
    val facts: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    /** Pins this exact revision for local export. Absent unless [status] is [MotionRevisionStatus.CURRENT]. */
    val manifestHash: String? = null,
)

@Serializable
data class MotionProjectSummaryDto(
    val projectId: String,
    val currentRevision: Int,
    val createdAt: String,
    val updatedAt: String,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
    /** Null for a lifetime story. */
    val year: Int? = null,
)

@Serializable
data class MotionProjectsResponseDto(val projects: List<MotionProjectSummaryDto>)
