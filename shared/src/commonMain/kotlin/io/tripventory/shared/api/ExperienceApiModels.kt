package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * `GET /api/v1/places/{id}/experience`: structured visit guidance for one attraction (TV-1035).
 * Every field is nullable: an empty catalogue cell means unknown and is never defaulted.
 * Every published guide includes sourceUrls and verifiedOn, even though the wire type permits null.
 * The endpoint answers `204` when no verified field exists for the place.
 */
@Serializable
data class ExperienceGuideDto(
    /** Month ranges such as `4-5,9-10`; a wrap such as `11-2` is allowed. */
    val bestMonths: String? = null,
    val avoidMonths: String? = null,
    val bestTimeOfDay: String? = null,
    /** `a-b` minutes on site for a typical visit. */
    val typicalDurationMin: String? = null,
    /** Localized signature moment, resolved for the caller's language. */
    val signatureExperience: String? = null,
    val signatureConditions: List<String>? = null,
    val weatherSensitivity: String? = null,
    val crowdSensitivity: String? = null,
    val reservation: String? = null,
    val access: List<String>? = null,
    val detourWorthiness: String? = null,
    /** Localized, factual photo tip. */
    val photoTip: String? = null,
    val sourceUrls: List<String>? = null,
    /** ISO date (`yyyy-MM-dd`) the row was last verified. */
    val verifiedOn: String? = null,
)
