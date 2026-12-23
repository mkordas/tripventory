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
    val relations: List<LogbookRelationDto> = emptyList(),
    /** Road-trip entry id for TRIP rows (not the activity id); null otherwise. */
    val targetId: String? = null,
    /** Recorded precision (`EXACT_INSTANT`, `DATE_ONLY`, `MONTH`, `YEAR`, etc.), when known. */
    val datePrecision: String? = null,
)

@Serializable
data class LogbookRelationDto(val relationType: String, val relatedActivityId: String, val relatedKind: String, val relatedTitle: String? = null)

/** One calendar year for the Era scrubber, with the running total up to and including that year. */
@Serializable
data class LogbookEraDto(val year: Int, val items: Int, val cumulativeItems: Int)

/** "On This Day" (TV-344): prior-year events on the device's local month/day. [highlights] are the first three of [entries] (first page only). */
@Serializable
data class OnThisDayPageDto(
    val date: String,
    val highlights: List<OnThisDayEntryDto> = emptyList(),
    val entries: List<OnThisDayEntryDto> = emptyList(),
    val nextCursor: String? = null
)

@Serializable
data class OnThisDayEntryDto(
    val activityId: String,
    /** FLIGHT, TRIP or VISIT. */
    val kind: String,
    val occurredOn: String,
    /** Whole calendar years before the requested date; shown as "N years ago", never as elapsed days. */
    val yearsAgo: Int,
    val title: String,
    val subtitle: String? = null,
    val geoEntityId: String? = null,
    val echoes: List<OnThisDayEchoDto> = emptyList(),
    val targetId: String? = null,
    /** Total earlier matching records, including those omitted from the bounded preview. */
    val echoCount: Int = echoes.size,
    val artKey: String? = null,
    val categoryCode: String? = null,
    val countryFlags: List<String> = emptyList()
)

/** An earlier independent visit to the same place, or flight through the same airport, on the same month/day. */
@Serializable
data class OnThisDayEchoDto(val activityId: String, val kind: String, val occurredOn: String, val yearsAgo: Int, val title: String, val sharedAirports: String? = null)
