package io.tripventory.timeline.application

import java.time.LocalDate
import java.util.Base64
import java.util.UUID

enum class LogbookKind { FLIGHT, TRIP, VISIT }

/** An explicit user-made link to another logbook item; there is never a parent Trip container. */
data class LogbookRelation(val relationType: String, val relatedActivityId: UUID, val relatedKind: String, val relatedTitle: String?)

data class LogbookEntry(
    val activityId: UUID,
    val kind: LogbookKind,
    /** Calendar date used for ordering; null when the user never dated the item (Tier E: no invented dates). */
    val occurredOn: LocalDate?,
    val endsOn: LocalDate?,
    val title: String,
    val subtitle: String?,
    val geoEntityId: UUID?,
    val relations: List<LogbookRelation>,
    /** Record to open: the road-trip entry id for TRIP (differs from [activityId]); null for FLIGHT and VISIT, which open by activity / place id. */
    val targetId: UUID? = null,
    val datePrecision: String? = null,
)

data class LogbookPage(val entries: List<LogbookEntry>, val nextCursor: String?, val eras: List<LogbookEra>)

/** One calendar year of the user's history with its cumulative count, for the Era scrubber. */
data class LogbookEra(val year: Int, val items: Int, val cumulativeItems: Int)

/** Opaque keyset position: (sort date, activity id). Undated items sort last, newest id first. */
data class LogbookCursor(val date: LocalDate?, val id: UUID) {
    fun encode(): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString("${date ?: "-"}|$id".toByteArray(Charsets.UTF_8))

    companion object {
        fun decode(raw: String): LogbookCursor = try {
            val text = String(Base64.getUrlDecoder().decode(raw), Charsets.UTF_8)
            val (date, id) = text.split('|', limit = 2)
            LogbookCursor(if (date == "-") null else LocalDate.parse(date), UUID.fromString(id))
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid logbook cursor")
        }
    }
}
