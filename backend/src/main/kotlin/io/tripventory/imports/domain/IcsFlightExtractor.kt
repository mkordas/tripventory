package io.tripventory.imports.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * A flight candidate deterministically extracted from one RFC-5545 `VEVENT` (`TV-253`).
 * Never invents clock times (`RV-02`) or placeholder flight numbers (Tier E).
 */
data class IcsExtractedFlight(
    val eventNumber: Int,
    val uid: String?,
    val summary: String,
    val originalEvent: String,
    val flightNumber: String?,
    val originIata: String?,
    val destinationIata: String?,
    val departureInstant: Instant?,
    val arrivalInstant: Instant?,
    val departureZoneId: ZoneId?,
    val arrivalZoneId: ZoneId?,
    val departureLocalDateTime: LocalDateTime?,
    val arrivalLocalDateTime: LocalDateTime?,
    val departureDate: LocalDate?,
    val arrivalDate: LocalDate?,
    val dateOnly: Boolean,
    val passengerHint: String?,
    val problems: List<CsvFieldProblem>
)

/**
 * Deterministic RFC-5545 `.ics` flight extractor.
 * Unfolds continuation lines (RFC-5545 §3.1), ignores nested `VALARM` blocks, skips non-flight events,
 * and extracts routes, optional flight numbers, timestamps/dates, and passenger hints into staging.
 */
object IcsFlightExtractor {
    private val basicDateTimeUtc = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val basicDateTimeLocal = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val basicDate = DateTimeFormatter.ofPattern("yyyyMMdd")

    // Route patterns: WAW → JFK, WAW -> JFK, WAW-JFK, WAW to JFK, (WAW) to (JFK)
    private val arrowRoutePattern = Regex("\\b([A-Z]{3})\\s*(?:→|->|–|—|-)\\s*([A-Z]{3})\\b")
    private val toRoutePattern = Regex("\\b([A-Z]{3})\\s+to\\s+([A-Z]{3})\\b")
    private val parenRoutePattern = Regex("\\(([A-Z]{3})\\)[^\\n]{0,60}?(?:→|->|–|—|-|\\bto\\b)[^\\n]{0,60}?\\(([A-Z]{3})\\)")
    private val fromLinePattern = Regex("(?im)^(?:from|origin|departure(?:\\s+airport)?):\\s*.*?\\b([A-Z]{3})\\b")
    private val toLinePattern = Regex("(?im)^(?:to|destination|arrival(?:\\s+airport)?):\\s*.*?\\b([A-Z]{3})\\b")

    // Flight number patterns: "Flight LO281", "Flight: LH 1363", or standalone carrier+digits with at least one letter
    private val explicitFlightPattern = Regex("(?i)\\bflight(?:\\s+(?:no\\.?|number|#))?[:\\s]+([A-Z0-9]{2,3})\\s?(\\d{1,4}[A-Z]?)\\b")
    private val standaloneFlightPattern = Regex("(?<![A-Z0-9])([A-Z]{2}|[A-Z]\\d|\\d[A-Z])\\s?(\\d{1,4}[A-Z]?)(?![A-Z0-9])")
    private val flightSignalPattern = Regex("(?i)\\bflight\\b|✈")

    // Passenger hint from DESCRIPTION lines like "Passenger: Jane Doe" or "Traveler: John Smith"
    private val descriptionPassengerPattern = Regex("(?im)^(?:passenger|traveler|traveller|passenger\\s+name):\\s*([^\\n]{2,120})$")

    private val nonAirportWords = setOf(
        "THE", "AND", "FOR", "ALL", "DAY", "VIA", "EST", "PST", "CST", "MST", "CET", "UTC", "GMT", "PDT", "EDT", "BST", "AIR", "FLY", "NEW", "OLD", "ONE", "TWO", "OUT", "OFF", "DUE"
    )

    fun extract(icsText: String): List<IcsExtractedFlight> {
        val unfolded = unfoldLines(icsText)
        val events = parseVEvents(unfolded)
        val extracted = mutableListOf<IcsExtractedFlight>()
        var eventNumber = 0
        for (event in events) {
            val summary = event.singleValue("SUMMARY").orEmpty()
            val description = event.singleValue("DESCRIPTION").orEmpty()
            val location = event.singleValue("LOCATION").orEmpty()
            val combinedText = listOf(summary, location, description).filter(String::isNotBlank).joinToString("\n")

            val route = extractRoute(summary, description, location)
            val flightNumber = extractFlightNumber(summary, description)
            val hasFlightSignal = route != null || flightSignalPattern.containsMatchIn(summary) ||
                (flightNumber != null && (flightSignalPattern.containsMatchIn(combinedText) || location.contains("(")))
            if (!hasFlightSignal) continue

            eventNumber++
            val problems = mutableListOf<CsvFieldProblem>()
            if (event.singleValue("STATUS")?.trim()?.uppercase() == "CANCELLED") {
                problems += CsvFieldProblem("CANCELED_FLIGHT", "Calendar event is marked as cancelled")
            }

            val origin = route?.first
            val destination = route?.second
            if (origin == null) problems += CsvFieldProblem("INVALID_ORIGIN", "Could not find a three-letter origin IATA code in the calendar event")
            if (destination == null) problems += CsvFieldProblem("INVALID_DESTINATION", "Could not find a three-letter destination IATA code in the calendar event")
            if (origin != null && destination == origin) {
                problems += CsvFieldProblem("INVALID_DESTINATION", "Destination must be a different airport")
            }

            val dtStart = event.firstProperty("DTSTART")?.let { parseDateTime(it, "INVALID_DEPARTURE_TIME", problems) }
                ?: run { problems += CsvFieldProblem("INVALID_DATE", "Calendar event is missing DTSTART"); null }
            val dtEnd = event.firstProperty("DTEND")?.let { parseDateTime(it, "INVALID_ARRIVAL_TIME", problems) }

            val dateOnly = dtStart == null || dtStart.dateOnly || dtEnd == null || dtEnd.dateOnly
            val departureDate = dtStart?.localDate
            val arrivalDate = when {
                dtStart == null -> null
                dtEnd == null -> departureDate
                dtEnd.dateOnly && dtEnd.localDate != null && departureDate != null && dtEnd.localDate.isAfter(departureDate) ->
                    // RFC-5545 all-day DTEND is exclusive (e.g., 20250618..20250619 is a single day 2025-06-18).
                    dtEnd.localDate.minusDays(1)
                else -> dtEnd.localDate ?: departureDate
            }

            if (dtStart?.instant != null && dtEnd?.instant != null && !dtStart.instant.isBefore(dtEnd.instant)) {
                problems += CsvFieldProblem("INVALID_ROUTE_TIME", "Arrival must be after departure")
            }

            extracted += IcsExtractedFlight(
                eventNumber = eventNumber,
                uid = event.singleValue("UID")?.trim()?.takeIf(String::isNotEmpty),
                summary = summary.ifBlank { listOfNotNull(flightNumber, route?.let { "${it.first} -> ${it.second}" }).joinToString(" ") },
                originalEvent = event.rawLines.joinToString("\n").take(2_000),
                flightNumber = flightNumber,
                originIata = origin,
                destinationIata = destination,
                departureInstant = if (dateOnly) null else dtStart?.instant,
                arrivalInstant = if (dateOnly) null else dtEnd?.instant,
                departureZoneId = if (dateOnly) null else dtStart?.zoneId,
                arrivalZoneId = if (dateOnly) null else dtEnd?.zoneId,
                departureLocalDateTime = if (dateOnly) null else dtStart?.localDateTime,
                arrivalLocalDateTime = if (dateOnly) null else dtEnd?.localDateTime,
                departureDate = departureDate,
                arrivalDate = arrivalDate,
                dateOnly = dateOnly,
                passengerHint = extractPassengerHint(event, description),
                problems = problems
            )
        }
        return extracted
    }

    internal fun unfoldLines(icsText: String): List<String> {
        val cleaned = icsText.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n")
        val result = mutableListOf<String>()
        for (line in cleaned.split('\n')) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + line.substring(1)
            } else if (line.isNotEmpty()) {
                result += line
            }
        }
        return result
    }

    private data class IcsProperty(val name: String, val params: Map<String, String>, val value: String)
    private data class RawVEvent(val properties: List<IcsProperty>, val rawLines: List<String>) {
        fun firstProperty(name: String): IcsProperty? = properties.firstOrNull { it.name == name }
        fun singleValue(name: String): String? = firstProperty(name)?.value
    }

    private fun parseVEvents(lines: List<String>): List<RawVEvent> {
        val events = mutableListOf<RawVEvent>()
        var inEvent = false
        var nestedDepth = 0
        var props = mutableListOf<IcsProperty>()
        var raw = mutableListOf<String>()

        for (line in lines) {
            val upper = line.trim().uppercase()
            when {
                upper == "BEGIN:VEVENT" -> {
                    inEvent = true; nestedDepth = 0; props = mutableListOf(); raw = mutableListOf(line)
                }
                upper == "END:VEVENT" && inEvent -> {
                    raw += line
                    events += RawVEvent(props, raw)
                    inEvent = false
                }
                inEvent && upper.startsWith("BEGIN:") -> nestedDepth++
                inEvent && upper.startsWith("END:") && nestedDepth > 0 -> nestedDepth--
                inEvent && nestedDepth == 0 -> {
                    raw += line
                    parseProperty(line)?.let { props += it }
                }
            }
        }
        return events
    }

    private fun parseProperty(line: String): IcsProperty? {
        val colon = findUnquotedColon(line)
        if (colon <= 0) return null
        val left = line.substring(0, colon)
        val rawValue = line.substring(colon + 1)
        val segments = splitUnquoted(left, ';')
        val name = segments.first().trim().uppercase()
        val params = buildMap {
            for (segment in segments.drop(1)) {
                val eq = segment.indexOf('=')
                if (eq > 0) {
                    val key = segment.substring(0, eq).trim().uppercase()
                    val v = segment.substring(eq + 1).trim().removeSurrounding("\"")
                    put(key, v)
                }
            }
        }
        val value = if (name in setOf("SUMMARY", "DESCRIPTION", "LOCATION")) unescapeText(rawValue) else rawValue
        return IcsProperty(name, params, value)
    }

    private fun findUnquotedColon(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ':' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    private fun splitUnquoted(text: String, delimiter: Char): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in text) {
            when {
                ch == '"' -> { inQuotes = !inQuotes; current.append(ch) }
                ch == delimiter && !inQuotes -> { parts += current.toString(); current.clear() }
                else -> current.append(ch)
            }
        }
        parts += current.toString()
        return parts
    }

    private fun unescapeText(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    'n', 'N' -> out.append('\n')
                    '\\' -> out.append('\\')
                    ',' -> out.append(',')
                    ';' -> out.append(';')
                    else -> out.append(value[i + 1])
                }
                i += 2
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }

    private fun extractRoute(summary: String, description: String, location: String): Pair<String, String>? {
        val candidates = listOf(summary, description, location)
        for (text in candidates) {
            parenRoutePattern.find(text)?.let { m ->
                val a = m.groupValues[1]; val b = m.groupValues[2]
                if (a !in nonAirportWords && b !in nonAirportWords) return a to b
            }
            arrowRoutePattern.find(text)?.let { m ->
                val a = m.groupValues[1]; val b = m.groupValues[2]
                if (a !in nonAirportWords && b !in nonAirportWords) return a to b
            }
            toRoutePattern.find(text)?.let { m ->
                val a = m.groupValues[1]; val b = m.groupValues[2]
                if (a !in nonAirportWords && b !in nonAirportWords) return a to b
            }
        }
        val from = fromLinePattern.find(description)?.groupValues?.get(1)?.takeIf { it !in nonAirportWords }
        val to = toLinePattern.find(description)?.groupValues?.get(1)?.takeIf { it !in nonAirportWords }
        if (from != null && to != null) return from to to
        return null
    }

    private fun extractFlightNumber(summary: String, description: String): String? {
        for (text in listOf(summary, description)) {
            explicitFlightPattern.find(text)?.let { m ->
                val combined = (m.groupValues[1] + m.groupValues[2]).uppercase()
                if (combined.any(Char::isLetter)) return combined
            }
        }
        standaloneFlightPattern.find(summary)?.let { m ->
            val combined = (m.groupValues[1] + m.groupValues[2]).uppercase()
            if (combined.any(Char::isLetter)) return combined
        }
        return null
    }

    private fun extractPassengerHint(event: RawVEvent, description: String): String? {
        descriptionPassengerPattern.find(description)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)?.let {
            return it.take(200)
        }
        val attendee = event.properties.firstOrNull { it.name == "ATTENDEE" } ?: return null
        val cn = attendee.params["CN"]?.trim()?.takeIf(String::isNotEmpty)
        if (cn != null) return cn.take(200)
        val mailto = attendee.value.trim().removePrefix("mailto:").removePrefix("MAILTO:").takeIf(String::isNotEmpty)
        return mailto?.take(200)
    }

    private data class ParsedIcsDateTime(
        val dateOnly: Boolean,
        val localDate: LocalDate?,
        val localDateTime: LocalDateTime?,
        val zoneId: ZoneId?,
        val instant: Instant?
    )

    private fun parseDateTime(prop: IcsProperty, code: String, problems: MutableList<CsvFieldProblem>): ParsedIcsDateTime? {
        val raw = prop.value.trim()
        val isDateValue = prop.params["VALUE"]?.equals("DATE", ignoreCase = true) == true || raw.length == 8
        if (isDateValue) {
            val date = runCatching { LocalDate.parse(raw.take(8), basicDate) }.getOrNull()
                ?: run { problems += CsvFieldProblem(code, "Calendar date must use YYYYMMDD"); return null }
            return ParsedIcsDateTime(true, date, null, null, null)
        }
        if (raw.endsWith("Z", ignoreCase = true)) {
            val ldt = runCatching { LocalDateTime.parse(raw.uppercase(), basicDateTimeUtc) }.getOrNull()
                ?: run { problems += CsvFieldProblem(code, "Calendar UTC timestamp must use YYYYMMDDTHHMMSSZ"); return null }
            val instant = ldt.toInstant(ZoneOffset.UTC)
            return ParsedIcsDateTime(false, ldt.toLocalDate(), ldt, ZoneOffset.UTC, instant)
        }
        val ldt = runCatching { LocalDateTime.parse(raw.uppercase(), basicDateTimeLocal) }.getOrNull()
            ?: run { problems += CsvFieldProblem(code, "Calendar timestamp must use YYYYMMDDTHHMMSS"); return null }
        val tzid = prop.params["TZID"]?.trim()?.takeIf(String::isNotEmpty)
        val zone = tzid?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        val instant = zone?.let { ldt.atZone(it).toInstant() }
        return ParsedIcsDateTime(false, ldt.toLocalDate(), ldt, zone, instant)
    }
}
