package io.tripventory.shared.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * `GET /api/v1/airports/{iata}/knowledge` (TV-1040): structured airport facts. An absent fact is unknown, so it is not listed.
 * `facts` is always present: an airport with no recorded facts returns an empty array (`{"facts":[]}`).
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AirportKnowledgeDto(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val facts: List<AirportFactDto> = emptyList(),
    /** Canonical physical airport identity when facts exist (or when includeDetails=true and briefing exists). */
    val airportId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val catalogueVersion: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val briefing: AirportBriefingDto? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val baggageAggregates: List<BaggageCheckAggregateDto>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wifiAggregates: List<WifiQualityAggregateDto>? = null,
)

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
    /** Localized human-readable value for a fresh text fact; raw key stays in value. */
    val localizedText: String? = null,
)
