package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** One fixed collection, including its whole bounded roster. Unknown editions have no counts. */
@Serializable
data class RegionalCollectionDto(
    val code: String,
    val state: String = "UNAVAILABLE",
    val edition: String? = null,
    val collected: Int? = null,
    val total: Int? = null,
    val members: List<RegionalMemberDto> = emptyList(),
    val missingCriterionIds: List<String> = emptyList(),
)

@Serializable
data class RegionalMemberDto(
    val criterionId: String,
    val collected: Boolean,
    val evidence: List<RegionalEvidenceDto> = emptyList(),
)

/** Owner-only link. The matched entity is distinct from the record that proves presence. */
@Serializable
data class RegionalEvidenceDto(
    val entityId: String,
    val entityType: String,
    val reason: String,
    val sourceKind: String,
    val sourceId: String,
    val path: List<String>,
    val target: EvidenceTargetDto,
)
