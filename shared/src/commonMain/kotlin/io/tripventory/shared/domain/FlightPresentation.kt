package io.tripventory.shared.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.math.abs
import kotlin.time.Instant

/** How the clock changes between two airports, from the UTC offsets in force at departure and arrival. */
data class TimeZoneChange(
    val departureOffsetMinutes: Int,
    val arrivalOffsetMinutes: Int,
    val sameZone: Boolean
) {
    /** Positive when the destination clock is ahead of the origin clock. */
    val shiftMinutes: Int get() = arrivalOffsetMinutes - departureOffsetMinutes
    val sameOffset: Boolean get() = shiftMinutes == 0

    companion object {
        fun of(departureZone: String, departureOffset: String, arrivalZone: String, arrivalOffset: String): TimeZoneChange? {
            val departure = parseOffsetMinutes(departureOffset) ?: return null
            val arrival = parseOffsetMinutes(arrivalOffset) ?: return null
            return TimeZoneChange(departure, arrival, sameZone = departureZone == arrivalZone)
        }
    }
}

/** `+01:00` or `Z` to minutes; null when it is not an offset. */
fun parseOffsetMinutes(offset: String): Int? {
    if (offset == "Z") return 0
    val match = Regex("([+-])(\\d{2}):?(\\d{2})").matchEntire(offset) ?: return null
    val minutes = match.groupValues[2].toInt() * 60 + match.groupValues[3].toInt()
    return if (match.groupValues[1] == "-") -minutes else minutes
}

/** `UTC+1`, `UTC-3:30`, `UTC`. */
fun formatUtcOffset(minutes: Int): String {
    if (minutes == 0) return "UTC"
    val sign = if (minutes < 0) "-" else "+"
    val hours = abs(minutes) / 60
    val rest = abs(minutes) % 60
    return "UTC$sign$hours" + if (rest == 0) "" else ":" + rest.toString().padStart(2, '0')
}

/** Whole days from now to departure: positive for the future, 0 for the same day, negative once it has left. */
fun daysUntil(departureEpochMillis: Long, nowEpochMillis: Long): Long {
    val delta = departureEpochMillis - nowEpochMillis
    return if (delta >= 0) delta / DAY_MILLIS else -((-delta + DAY_MILLIS - 1) / DAY_MILLIS)
}

private const val DAY_MILLIS = 86_400_000L

fun parseInstantMillis(iso: String): Long? = runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrNull()

/** `2h 50m`. */
fun formatDuration(minutes: Long): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0L -> "${rest}m"
        rest == 0L -> "${hours}h"
        else -> "${hours}h ${rest}m"
    }
}

/** What a calendar entry or a shared message needs; strings are already formatted for the reader. */
data class FlightShareFacts(
    val flightId: String,
    val flightNumber: String,
    val originIata: String,
    val destinationIata: String,
    val originName: String?,
    val destinationName: String?,
    val departureLocal: String,
    val arrivalLocal: String,
    val departureInstantUtc: String,
    val arrivalInstantUtc: String,
    val bookingCode: String? = null
)

object FlightShareText {
    /** Plain text for any messenger. Never contains the user's identity or booking code, only safe flight facts. */
    fun build(facts: FlightShareFacts): String = buildString {
        append("✈ " + listOf(facts.flightNumber, "${facts.originIata} → ${facts.destinationIata}").filter { it.isNotBlank() }.joinToString("  ") + "\n")
        append("${facts.originName ?: facts.originIata} → ${facts.destinationName ?: facts.destinationIata}\n")
        append("Departs ${facts.departureLocal.replace('T', ' ')} (local)\n")
        append("Arrives ${facts.arrivalLocal.replace('T', ' ')} (local)")
    }
}

/** RFC 5545 calendar files retain the precision of the recorded flight. */
object FlightCalendarFile {
    fun build(facts: FlightShareFacts): String? {
        val start = icsInstant(facts.departureInstantUtc) ?: return null
        val end = icsInstant(facts.arrivalInstantUtc) ?: return null
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//Tripventory//Flight//EN")
            add("CALSCALE:GREGORIAN")
            add("BEGIN:VEVENT")
            add("UID:flight-${facts.flightId}@tripventory")
            add("DTSTAMP:$start")
            add("DTSTART:$start")
            add("DTEND:$end")
            add("SUMMARY:" + escape("${facts.flightNumber} ${facts.originIata} → ${facts.destinationIata}".trim()))
            add("LOCATION:" + escape("${facts.originName ?: facts.originIata} (${facts.originIata})"))
            add("DESCRIPTION:" + escape(buildString {
                append("${facts.originName ?: facts.originIata} to ${facts.destinationName ?: facts.destinationIata}")
                append("\nDeparts ${facts.departureLocal.replace('T', ' ')} local, arrives ${facts.arrivalLocal.replace('T', ' ')} local")
                facts.bookingCode?.let { append("\nBooking $it") }
            }))
            add("END:VEVENT")
            add("END:VCALENDAR")
        }
        return lines.joinToString("\r\n", postfix = "\r\n") { fold(it) }
    }

    /** A single all-day marker on the recorded local departure date, not a reconstruction of flight times. */
    fun buildDateOnly(facts: FlightShareFacts, generatedAt: Instant): String? {
        val departure = parseDate(facts.departureLocal) ?: return null
        val end = departure.plus(1, DateTimeUnit.DAY)
        if (end.year !in 0..9999) return null
        val arrival = parseDate(facts.arrivalLocal)
        val stamp = icsInstant(generatedAt.toString()) ?: return null
        val route = "${facts.originIata} → ${facts.destinationIata}"
        val title = listOf(facts.flightNumber, route).filter { it.isNotBlank() }.joinToString(" ")
        return listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Tripventory//Flight//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:flight-${facts.flightId}@tripventory",
            "DTSTAMP:$stamp",
            "DTSTART;VALUE=DATE:${departure.toString().replace("-", "")}",
            "DTEND;VALUE=DATE:${end.toString().replace("-", "")}",
            "TRANSP:TRANSPARENT",
            "CLASS:PRIVATE",
            "SUMMARY:" + escape(title),
            "DESCRIPTION:" + escape(buildString {
                append("Historical flight; times not recorded.")
                arrival?.let { append("\nRecorded local arrival date: $it.") }
            }),
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n", postfix = "\r\n") { fold(it) }
    }

    /** Multi-segment RFC 5545 calendar export with unique UID per leg. Honors date-only precision. */
    fun buildMulti(items: List<Pair<FlightShareFacts, Boolean>>, generatedAt: Instant): String? {
        if (items.isEmpty()) return null
        val stamp = icsInstant(generatedAt.toString()) ?: return null
        val events = mutableListOf<List<String>>()
        for ((facts, dateOnly) in items) {
            val event = if (dateOnly) {
                val departure = parseDate(facts.departureLocal) ?: continue
                val end = departure.plus(1, DateTimeUnit.DAY)
                if (end.year !in 0..9999) continue
                val arrival = parseDate(facts.arrivalLocal)
                val route = "${facts.originIata} → ${facts.destinationIata}"
                val title = listOf(facts.flightNumber, route).filter { it.isNotBlank() }.joinToString(" ")
                listOf(
                    "BEGIN:VEVENT",
                    "UID:flight-${facts.flightId}@tripventory",
                    "DTSTAMP:$stamp",
                    "DTSTART;VALUE=DATE:${departure.toString().replace("-", "")}",
                    "DTEND;VALUE=DATE:${end.toString().replace("-", "")}",
                    "TRANSP:TRANSPARENT",
                    "CLASS:PRIVATE",
                    "SUMMARY:" + escape(title),
                    "DESCRIPTION:" + escape(buildString {
                        append("Historical flight; times not recorded.")
                        arrival?.let { append("\nRecorded local arrival date: $it.") }
                    }),
                    "END:VEVENT",
                )
            } else {
                val start = icsInstant(facts.departureInstantUtc) ?: continue
                val end = icsInstant(facts.arrivalInstantUtc) ?: continue
                listOf(
                    "BEGIN:VEVENT",
                    "UID:flight-${facts.flightId}@tripventory",
                    "DTSTAMP:$stamp",
                    "DTSTART:$start",
                    "DTEND:$end",
                    "SUMMARY:" + escape("${facts.flightNumber} ${facts.originIata} → ${facts.destinationIata}".trim()),
                    "LOCATION:" + escape("${facts.originName ?: facts.originIata} (${facts.originIata})"),
                    "DESCRIPTION:" + escape(buildString {
                        append("${facts.originName ?: facts.originIata} to ${facts.destinationName ?: facts.destinationIata}")
                        append("\nDeparts ${facts.departureLocal.replace('T', ' ')} local, arrives ${facts.arrivalLocal.replace('T', ' ')} local")
                        facts.bookingCode?.let { append("\nBooking $it") }
                    }),
                    "END:VEVENT",
                )
            }
            events += event
        }
        if (events.isEmpty()) return null
        val lines = buildList {
            add("BEGIN:VCALENDAR")
            add("VERSION:2.0")
            add("PRODID:-//Tripventory//Flight//EN")
            add("CALSCALE:GREGORIAN")
            events.forEach { addAll(it) }
            add("END:VCALENDAR")
        }
        return lines.joinToString("\r\n", postfix = "\r\n") { fold(it) }
    }

    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    private fun parseDate(value: String): LocalDate? =
        value.takeIf(datePattern::matches)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun icsInstant(iso: String): String? =
        runCatching { Instant.parse(iso).toString() }.getOrNull()
            ?.removeSuffix("Z")?.substringBefore('.')?.replace("-", "")?.replace(":", "")?.plus("Z")

    private fun escape(text: String): String =
        text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")

    /** Lines longer than 75 characters continue on the next line after a single space. */
    private fun fold(line: String): String {
        if (line.length <= 75) return line
        val parts = mutableListOf(line.take(75))
        var rest = line.drop(75)
        while (rest.isNotEmpty()) { parts += " " + rest.take(74); rest = rest.drop(74) }
        return parts.joinToString("\r\n")
    }
}

/** ISO weekday (1 = Monday … 7 = Sunday) of a `YYYY-MM-DD…` local date, or null when it is not a date. */
fun isoDayOfWeek(isoDate: String): Int? = runCatching {
    kotlinx.datetime.LocalDate.parse(isoDate.substringBefore('T').take(10)).dayOfWeek.ordinal + 1
}.getOrNull()
