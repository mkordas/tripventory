package io.tripventory.story.application

import io.tripventory.shared.api.StoryLegDatesDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDateSemantics
import java.time.LocalDate

internal fun StoryLegDatesDto.validated(): StoryLegDatesDto {
    fun date(value: String) = try {
        LocalDate.parse(value)
    } catch (_: java.time.format.DateTimeParseException) {
        throw IllegalArgumentException("Invalid journey leg date")
    }
    val start = date(startsOn)
    val end = endsOn?.let(::date)
    require(semantics in setOf("POINT", "WINDOW", "DURATION", "UNSPECIFIED"))
    require(end == null || !end.isBefore(start))
    require(semantics != "POINT" || end == null || end == start)
    return this
}

/** The first demo format omitted a POINT's redundant end. Do not invent an end for other semantics. */
internal fun StoryLegDatesDto.toCanonicalTime(): StoryTimeDto {
    validated()
    val end = endsOn ?: startsOn.takeIf { semantics == "POINT" }
    val precision = when {
        end == null -> VisitDatePrecision.OPEN_ENDED
        end == startsOn -> VisitDatePrecision.EXACT_DAY
        else -> VisitDatePrecision.DATE_RANGE
    }
    return StoryTimeDto(precision = precision.name, semantics = semantics,
        startsOn = startsOn, endsOn = end, approximate = approximate)
}

/** The canonical contract owns writes; accept the earlier input format without discarding evidence. */
internal fun StoryLegDraftDto.canonicalTime(): StoryTimeDto? {
    val legacy = dates?.toCanonicalTime()
    require(time == null || legacy == null || time == legacy) { "Conflicting journey leg dates" }
    return (time ?: legacy)?.also {
        try {
            VisitDateRange.normalize(VisitDatePrecision.valueOf(it.precision.uppercase()),
                it.startsOn?.let(LocalDate::parse), it.endsOn?.let(LocalDate::parse))
        } catch (_: java.time.format.DateTimeParseException) {
            throw IllegalArgumentException("Invalid journey leg date")
        }
        VisitDateSemantics.valueOf(it.semantics.uppercase())
    }
}
