package io.tripventory.shared.api

import io.tripventory.shared.livemoments.LiveConsentKind
import kotlinx.serialization.Serializable

/** An active consent of one circle (TV-1051). Kinds that are missing from the list are off. */
@Serializable
data class CircleConsentDto(
    val kind: LiveConsentKind,
    val grantedAt: String,
    val expiresAt: String,
)

@Serializable
data class SharingCircleDto(
    val id: String,
    val name: String,
    val createdAt: String,
    val consents: List<CircleConsentDto> = emptyList(),
)

@Serializable
data class SharingCirclesResponseDto(
    val defaultVisibility: PrivacyVisibilityDto = PrivacyVisibilityDto.ONLY_ME,
    val circles: List<SharingCircleDto> = emptyList(),
)

@Serializable
data class CreateSharingCircleRequestDto(val name: String)

/** [expiresAt] is an ISO-8601 instant, at most 30 days ahead; without it the consent lasts 14 days. */
@Serializable
data class GrantCircleConsentRequestDto(val expiresAt: String? = null)
