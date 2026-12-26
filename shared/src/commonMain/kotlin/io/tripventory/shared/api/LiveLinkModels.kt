package io.tripventory.shared.api

import io.tripventory.shared.livemoments.LiveMomentKind
import kotlinx.serialization.Serializable

@Serializable
data class IssueLiveLinkRequestDto(val expiresAt: String)

@Serializable
data class IssuedLiveLinkDto(val id: String, val token: String, val expiresAt: String) {
    override fun toString() = "IssuedLiveLinkDto(id=$id, expiresAt=$expiresAt)"
}

@Serializable
data class PublicLivePageDto(
    val linkId: String,
    val expiresAt: String,
    val moments: List<PublicLiveMomentDto>,
    val cursor: String,
    val notification: String,
    val generic: String,
)

/** Only catalogue geometry is public. No source event, device location or raw payload crosses this boundary. */
@Serializable
data class PublicLiveMomentDto(
    val id: String,
    val kind: LiveMomentKind,
    val templateKey: String,
    val placeEntityId: String?,
    val placeName: String?,
    val localTime: String,
    val point: GeoPointDto?,
    val departurePoint: GeoPointDto?,
    val ordinal: Int?,
    val denominator: Int?,
    val count: Int?,
    /** Public catalogue art key for the place miniature (attractions and cities only); never user data. */
    val artKey: String? = null,
)
