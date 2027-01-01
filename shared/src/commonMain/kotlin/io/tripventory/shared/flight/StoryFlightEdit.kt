package io.tripventory.shared.flight

import io.tripventory.shared.api.StoryFlightDraftDto
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * A told or typed flight number. Every real number carries a digit, so model placeholders
 * such as "UNKNOWN" or "N/A" mean the number was never told. It is always optional.
 */
fun storyFlightNumber(raw: String?): String? =
    raw?.filterNot(Char::isWhitespace)?.uppercase()?.takeIf { value -> value.any(Char::isDigit) }

/** A planned flight can only be saved with both local clock times; a date alone is history. */
val StoryFlightDraftDto.needsTimes: Boolean
    get() = status == "PLANNED" && (departureTime.isNullOrBlank() || arrivalTime.isNullOrBlank())

/** What the review's inline flight editor may change. [date] is null while the story's coarse date stands. */
data class StoryFlightEdit(
    val flightNumber: String,
    val originAirportId: String?,
    val originIata: String?,
    val destinationAirportId: String?,
    val destinationIata: String?,
    val date: String?,
    val departureTime: String,
    val arrivalTime: String
)

/** [today] is ISO `yyyy-MM-dd`. An arrival clock earlier than the departure clock means the next day. */
fun StoryFlightDraftDto.applyEdit(edit: StoryFlightEdit, today: String): StoryFlightDraftDto {
    val originChanged = edit.originAirportId != originAirportId
    val destinationChanged = edit.destinationAirportId != destinationAirportId
    val base = copy(
        flightNumber = storyFlightNumber(edit.flightNumber),
        originAirportId = edit.originAirportId,
        originIata = edit.originIata,
        originLabel = if (originChanged) edit.originIata else originLabel,
        originOptions = if (originChanged) emptyList() else originOptions,
        destinationAirportId = edit.destinationAirportId,
        destinationIata = edit.destinationIata,
        destinationLabel = if (destinationChanged) edit.destinationIata else destinationLabel,
        destinationOptions = if (destinationChanged) emptyList() else destinationOptions
    )
    val date = edit.date ?: return base
    val departs = edit.departureTime.ifBlank { null }
    val arrives = edit.arrivalTime.ifBlank { null }
    val timed = departs != null && arrives != null
    val unchanged = date == departureDate && departs == departureTime && arrives == arrivalTime
    val arrivalDay = when {
        unchanged -> arrivalDate
        timed && arrives!! < departs!! -> LocalDate.parse(date).plus(1, DateTimeUnit.DAY).toString()
        else -> date
    }
    return base.copy(
        departureDate = date,
        arrivalDate = arrivalDay,
        departureTime = departs,
        arrivalTime = arrives,
        timePrecision = if (timed) "EXACT_INSTANT" else "DATE_ONLY",
        status = if (date > today) "PLANNED" else "COMPLETED",
        yearUnknown = false,
        knownMonthDay = null,
        dayUnknown = false,
        dateUnknown = false,
        knownYear = null
    )
}
