package io.tripventory.compose

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/** Calendar-relative text, using the departure airport's date rather than rounded 24-hour periods. */
internal fun flightRelativeDateLabel(departure: LocalDate, today: LocalDate, status: String, strings: UiStrings): String? {
    val days = today.daysUntil(departure)
    if (status == "PLANNED" || status == "CONFIRMED") return when {
        days > 1 -> strings.text(UiTextAviation.FLIGHTD_IN_DAYS, days)
        days == 1 -> strings.text(UiTextAviation.FLIGHTD_TOMORROW)
        days == 0 -> strings.text(UiTextAviation.FLIGHTD_TODAY)
        else -> null
    }
    if ((status != "COMPLETED" && status != "DIVERTED") || days > 0) return null
    if (days == 0) return strings.text(UiTextAviation.FLIGHTD_FLEW_TODAY)
    if (days == -1) return strings.text(UiTextAviation.FLIGHTD_YESTERDAY)
    var years = today.year - departure.year
    if (departure.plus(years, DateTimeUnit.YEAR) > today) years--
    if (years == 0) return strings.text(UiTextAviation.FLIGHTD_DAYS_AGO, -days)

    val remaining = departure.plus(years, DateTimeUnit.YEAR).daysUntil(today)
    val yearKey = when {
        years == 1 -> UiTextAviation.FLIGHTD_AGE_YEAR_ONE
        years % 10 in 2..4 && years % 100 !in 12..14 -> UiTextAviation.FLIGHTD_AGE_YEAR_FEW
        else -> UiTextAviation.FLIGHTD_AGE_YEAR_MANY
    }
    val yearText = strings.text(yearKey, years)
    val age = if (remaining == 0) yearText else strings.text(
        UiTextAviation.FLIGHTD_AGE_JOIN,
        yearText,
        strings.text(if (remaining == 1) UiTextAviation.FLIGHTD_AGE_DAY_ONE else UiTextAviation.FLIGHTD_AGE_DAY_MANY, remaining)
    )
    return strings.text(UiTextAviation.FLIGHTD_AGE_AGO, age)
}
