package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Life Logbook (TV-244): flights, trips and visits in one newest-first stream; pass [nextCursor] back to get the following page. */
@Serializable
data class LogbookPageDto(val entries: List<LogbookEntryDto>, val nextCursor: String? = null, val eras: List<LogbookEraDto> = emptyList())

@Serializable
data class LogbookEntryDto(
    val activityId: String,
    /** FLIGHT, TRIP or VISIT. */
    val kind: String,
    /** ISO date, or null when the user never dated the item. */
    val occurredOn: String? = null,
    val endsOn: String? = null,
    val title: String,
    val subtitle: String? = null,
    val geoEntityId: String? = null,
    val relations: List<LogbookRelationDto> = emptyList()
)

@Serializable
data class LogbookRelationDto(val relationType: String, val relatedActivityId: String, val relatedKind: String, val relatedTitle: String? = null)

/** One calendar year for the Era scrubber, with the running total up to and including that year. */
@Serializable
data class LogbookEraDto(val year: Int, val items: Int, val cumulativeItems: Int)
