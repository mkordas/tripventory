package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * `GET /api/v1/airports/{iata}/knowledge` (TV-1040): structured airport facts. An absent fact is unknown, so it is not listed.
 * An airport with no recorded facts returns an empty list; the server may omit it, and clients read an absent list as empty.
 */
@Serializable
data class AirportKnowledgeDto(val facts: List<AirportFactDto> = emptyList())

/**
 * One airport fact. [value] is `YES`/`NO`, an integer as text, or a localized key for text facts.
 * It is null when the fact is stale: a fact verified more than 24 months before the request date is returned as unknown.
 */
@Serializable
data class AirportFactDto(
    val code: String,
    val value: String?,
    val sourceUrls: List<String>,
    /** ISO `yyyy-MM-dd` (DATE_ONLY). */
    val verifiedOn: String,
    val stale: Boolean,
)
