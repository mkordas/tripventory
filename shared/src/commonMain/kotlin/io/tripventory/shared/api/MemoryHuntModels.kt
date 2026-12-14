package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * `GET /api/v1/entities/{id}/memory-hunt` (TV-353): one keyset page of places the caller has not yet marked, inside one
 * confirmed destination (a collected country, or a collected national capital / World Top Cities 250 city). Read-only: an
 * item is only a prompt, it never becomes a visit until the user confirms it through the normal check-in.
 */
@Serializable
data class MemoryHuntPageDto(val items: List<MemoryHuntItemDto> = emptyList(), val nextCursor: String? = null)

@Serializable
data class MemoryHuntItemDto(
    val geoEntityId: String,
    val name: String,
    val categoryCode: String? = null,
    val categoryCodes: List<String> = emptyList(),
    val sets: List<LastMemberSetDto> = emptyList(),
    val artKey: String? = null,
    val rarityTier: String? = null,
    val tp: Int? = null
)
