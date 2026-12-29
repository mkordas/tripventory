package io.tripventory.story.application

import io.tripventory.shared.api.StoryLegDatesDto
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
