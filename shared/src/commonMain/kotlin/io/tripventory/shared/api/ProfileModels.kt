package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** TV-378: the signed-in user's own profile. `firstNameSource` is `GOOGLE` or `USER`; both null when empty. */
@Serializable
data class ProfileDto(
    val firstName: String? = null,
    val firstNameSource: String? = null
)

/** A blank or null `firstName` clears the stored name (the next Google sign-in may refill it). */
@Serializable
data class UpdateProfileRequestDto(
    val firstName: String? = null
)
