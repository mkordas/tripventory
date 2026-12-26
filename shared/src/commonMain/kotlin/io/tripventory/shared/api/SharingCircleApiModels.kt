package io.tripventory.shared.api

import io.tripventory.shared.livemoments.LiveConsentKind
import kotlinx.serialization.Serializable

/** An active consent of one circle (TV-1051). Kinds that are missing from the list are off. */
@Serializable
data class CircleConsentDto(
    val kind: LiveConsentKind,
    val grantedAt: String,
    val expiresAt: String,
    val id: String? = null,
)

/** An active live link of one circle (TV-1052). The secret is shown once at issue time, so only metadata is listed. */
@Serializable
data class CircleLinkDto(
    val id: String,
    val createdAt: String,
    val expiresAt: String,
)

@Serializable
data class SharingCircleDto(
    val id: String,
    val name: String,
    val createdAt: String,
    val consents: List<CircleConsentDto> = emptyList(),
    val links: List<CircleLinkDto> = emptyList(),
)

@Serializable
data class SharingCirclesResponseDto(
    val defaultVisibility: PrivacyVisibilityDto = PrivacyVisibilityDto.ONLY_ME,
    val circles: List<SharingCircleDto> = emptyList(),
)

@Serializable
data class CreateSharingCircleRequestDto(val name: String)

/**
 * [expiresAt] is an ISO-8601 instant, at most 30 days ahead. Without it a new consent lasts 14 days and an active one
 * keeps its expiry.
 */
@Serializable
data class GrantCircleConsentRequestDto(val expiresAt: String? = null)

/** Change the entire active consent window, but never create or revive an expired/revoked grant. */
@Serializable
data class UpdateCircleConsentExpiryRequestDto(
    val expiresAt: String,
    val expectedActive: List<CircleConsentDto>,
)
