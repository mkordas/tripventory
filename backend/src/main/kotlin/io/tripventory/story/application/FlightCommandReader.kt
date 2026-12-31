package io.tripventory.story.application

import io.tripventory.shared.offline.places.PlaceSearchIndex
import java.time.DateTimeException
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

internal data class SpokenSegment(
    val from: String,
    val to: String,
    val date: String,
    /** Original text of the direction, including the shared date. */
    val evidence: String,
    val returning: Boolean,
    val requiresKnownDestination: Boolean = false
)

/** Recognize only entire, explicitly dated flight commands. Resolution belongs to the caller. */
internal object FlightCommandReader {
    private val token = Regex("""\b\d{1,2}\.\d{1,2}\.\d{4}\b|[^\s,.;:!?]+""")
    private val durationPattern = Regex(
        """(?:(?:\d+|jedna|dwie|trzy|cztery|piec|szesc|siedem|osiem|dziewiec|dziesiec|kilka|pol|poltorej) )?(?:godzine|godziny|godzin|minut|minuty)"""
    )
    private val nameWord = Regex("""\p{L}[\p{L}\p{M}]*(?:[-'’][\p{L}\p{M}]+)*""")
    private val iso = Regex("""\d{4}-\d{2}-\d{2}""")
    private val numericDate = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{4})""")
    private val year = Regex("""\d{4}""")
    private val day = Regex("""(\d{1,2})(st|nd|rd|th)?""")

    private fun months(locale: Locale) = Month.values().associateBy {
        PlaceSearchIndex.fold(it.getDisplayName(TextStyle.FULL, locale))
    }

    private val polishMonths = months(Locale.forLanguageTag("pl"))
    private val englishMonths = months(Locale.ENGLISH)

    private class Grammar(
        val prefix: Regex,
        val turnaround: Regex,
        val conjunction: Set<String>,
        val transition: Set<String>,
        val flight: Set<String>,
        val from: Set<String>,
        val to: String,
        val transfers: List<List<String>>,
        val reversePhrases: Set<String>,
        excluded: Set<String>
    ) {
        val boundaries = excluded + transfers.map { it.first() } + conjunction + transition + flight + from + to
    }

    private val polish = Grammar(
        Regex("""^(?:(?:(?:dodaj|no[- ]daj|zapisz) (?:mi |prosze )?)?(?:moj |moje )?loty?|${PolishFlightNarration.flightVerbs.joinToString("|")}) """),
        Regex(""" (?:oraz |i |a |no i |potem )?(?:lot )?(?:powrotny|powrot|z powrotem|w drodze powrotnej|wrocil[ae]m|wrocilismy|wrocilysmy|wracal[ae]m|wracalismy|wracalysmy) """),
        setOf("i", "oraz", "a"),
        setOf("ktory", "kolejny", "dalej", "stamtad", "pozniej", "potem", "nastepnie"),
        setOf("wylot", "lot", "samolotem") + PolishFlightNarration.flightVerbs,
        setOf("z", "ze"),
        "do",
        listOf(listOf("przez"), listOf("via"), listOf("z", "przesiadka", "w"),
            listOf("z", "przesiadka", "we"), listOf("z", "przesiadkami", "w"), listOf("z", "przesiadkami", "we")),
        setOf("ta sama trasa", "tak samo"),
        setOf("sam", "sama", "razem", "zawodowo", "pierwszy", "wczoraj", "dzisiaj", "jutro", "juz", "bezposrednio",
            "chyba", "okolo", "moze", "czy", "znaczy", "raczej", "prawdopodobnie", "jednak",
            "rano", "wieczorem", "sluzbowo", "mniej", "pomylilem", "pomylilam", "przepraszam", "bez", "odwolany", "odwolano", "nie", "albo", "lub", "mial", "od", "przesiadka", "przesiadkami",
            "powrot", "powrotny", "w", "we", "na", "ale", "tez", "przez", "po", "tam",
            "zwiedzilem", "zwiedzilam", "odwiedzilem", "odwiedzilam", "bylem", "bylam", "nocleg", "noclegiem", "pobyt",
            "pobytem", "zwiedzanie", "zwiedzaniem", "pociagiem", "autobusem", "samochodem",
            "koleja", "promem", "taksowka", "gdzie")
    )
    private val english = Grammar(
        EnglishFlightNarration.prefix,
        EnglishFlightNarration.turnaround,
        setOf("and"),
        setOf("then", "next", "onward", "connecting"),
        setOf("flight"),
        setOf("from"),
        "to",
        listOf(listOf("via"), listOf("had", "a", "layover", "in"), listOf("with", "a", "layover", "in"), listOf("with", "a", "connection", "in")),
        setOf("the same way", "by the same route", "via the same route"),
        EnglishFlightNarration.modifiers + setOf("by", "flew", "caught", "connected", "probably", "maybe", "around", "roughly", "actually", "train", "bus", "car", "hotel", "overnight", "sightseeing", "was", "or", "not", "never", "return", "returning", "back", "i", "we", "also", "but", "in", "on", "at", "for", "with", "via",
            "before", "after", "where", "visited", "stayed", "visit", "stay", "cancelled", "canceled")
    )

    fun parse(text: String): List<SpokenSegment>? {
        val words = token.findAll(text).toList()
        val keys = words.map { PlaceSearchIndex.fold(it.value) }
        val command = keys.joinToString(" ")
        // With a leading date require an explicit flight verb immediately afterwards.
        fun startsDatedFlight(start: Int, end: Int): Boolean = keys.getOrNull(start) == "on" &&
            (start + 2..minOf(end - 2, start + 8)).any { limit ->
                keys[limit] in setOf("i", "we") && keys[limit + 1] == "flew" &&
                    date(keys.subList(start, limit), english)?.second == limit - start
            }
        val leadingEnglish = startsDatedFlight(0, keys.size)
        val grammar = if (leadingEnglish || english.prefix.containsMatchIn(command)) english else polish
        val intro = if (grammar === polish) PolishFlightNarration.introductionSize(command) else 0
        val prefix = grammar.prefix.find(keys.drop(intro).joinToString(" "))
        val prefixSize = when {
            leadingEnglish -> 0
            prefix != null -> intro + prefix.value.count { it == ' ' }
            grammar === polish && narrativeStart(keys, intro) -> intro
            else -> return null
        }
        val turns = grammar.turnaround.findAll(command).toList()
        if (turns.size > 1) return null
        val turn = turns.singleOrNull()
        val split = turn?.let { command.take(it.range.first).count { c -> c == ' ' } + 1 } ?: words.size
        val segments = mutableListOf<SpokenSegment>()

        // A date closes the preceding group of legs. A single leading date
        // covers the direction instead. Keep a separate source span for each group.
        fun group(start: Int, end: Int, returning: Boolean, evidenceFrom: Int): Boolean {
            if (start >= end) return false
            var groupStart = start
            var evidenceStart = evidenceFrom
            var previous = segments.lastOrNull()?.to
            var parsed = false
            for (limit in start + 1..end) {
                if (limit < end && grammar === polish && keys[limit] in setOf("roku", "r")) continue
                val span = keys.subList(groupStart, limit)
                val (day, length) = date(span, grammar)
                    ?: (if (grammar === english && limit == end) monthDay(span) else null)
                    ?: continue
                val dateStart = limit - length
                val leading = dateStart == start
                if (dateStart == groupStart && !leading) return false
                val routeStart = if (leading) limit else groupStart
                val routeEnd = when {
                    leading -> end
                    grammar === polish -> PolishFlightNarration.beforeDate(keys, routeStart, dateStart)
                    returning && keys.getOrNull(dateStart - 1) == "was" -> dateStart - 1
                    else -> dateStart
                }
                val evidenceEnd = if (leading) end else limit
                val evidence = text.substring(words[evidenceStart].range.first, words[evidenceEnd - 1].range.last + 1)
                // "Flew back" only identifies a route when the outbound was a single flight.
                if (grammar === english && returning && segments.size == 1 && evidenceEnd == end &&
                    keys.subList(routeStart, routeEnd).joinToString(" ") in setOf("", "home") &&
                    turn?.value?.trim()?.endsWith("back") == true
                ) {
                    val outbound = segments.single()
                    segments += SpokenSegment(outbound.to, outbound.from, day, evidence, true)
                    return true
                }
                // Reverse only explicitly repeated itineraries, never infer a transfer between airports.
                if (returning && !parsed && evidenceEnd == end &&
                    keys.subList(routeStart, routeEnd).joinToString(" ") in grammar.reversePhrases
                ) {
                    segments += segments.asReversed().map { SpokenSegment(it.to, it.from, day, evidence, true) }
                    return true
                }
                val route = RouteReader(text, words, keys, grammar, routeStart, routeEnd)
                val legs = route.read(previous) ?: return false
                for ((from, to) in legs) segments += SpokenSegment(from, to, day, evidence, returning, to in route.destinationsToVerify)
                previous = legs.last().second
                parsed = true
                if (leading) return true
                groupStart = limit
                evidenceStart = limit
            }
            return parsed && groupStart == end
        }

        fun direction(start: Int, end: Int, returning: Boolean): Boolean {
            var first = start
            var evidenceFrom = if (returning) split else 0
            if (grammar === english && startsDatedFlight(start, end)) {
                for (i in start + 1 until end) {
                    if (!startsDatedFlight(i, end)) continue
                    if (!group(first, i, returning, evidenceFrom)) return false
                    first = i
                    evidenceFrom = i
                }
            }
            return group(first, end, returning, evidenceFrom)
        }

        if (!direction(prefixSize, split, false)) return null
        if (turn != null) {
            val start = split + turn.value.trim().split(' ').size
            if (!direction(start, words.size, true)) return null
        }
        return segments
    }

    // Accept a date before the verb or a verb immediately after a complete route.
    // A bare "from ... to ..." is not evidence that the speaker flew.
    private fun narrativeStart(keys: List<String>, start: Int): Boolean {
        val verb = keys.indexOfFirst { it in PolishFlightNarration.flightVerbs }
        if (verb <= start) return false
        if (keys[start] in polish.from) {
            if (verb > start + 1 && (start + 1 until verb).none { keys[it] in polish.boundaries }) return true
            val suffix = date(keys, polish) ?: return false
            return verb == keys.size - suffix.second - 1
        }
        val leading = date(keys.subList(start, verb), polish) ?: return false
        return leading.second == verb - start
    }

    private class RouteReader(
        val text: String,
        val words: List<MatchResult>,
        val keys: List<String>,
        val grammar: Grammar,
        var cursor: Int,
        val end: Int
    ) {
        private fun consume(options: Set<String>): Boolean {
            if (cursor >= end || keys[cursor] !in options) return false
            cursor++
            return true
        }

        private fun endpoint(): String? {
            val first = cursor
            while (cursor < end && keys[cursor] !in grammar.boundaries) {
                if (!nameWord.matches(words[cursor].value) || cursor - first >= 5) return null
                if (cursor > first) {
                    val preceding = words[cursor - 1]
                    val gap = text.substring(preceding.range.last + 1, words[cursor].range.first)
                    if (gap.isNotBlank() && !(preceding.value.length <= 3 && gap.trim() == ".")) return null
                }
                cursor++
            }
            if (cursor == first) return null
            return text.substring(words[first].range.first, words[cursor - 1].range.last + 1)
        }

        val destinationsToVerify = mutableSetOf<String>()

        // A trailing "przez godzinę" describes elapsed time, not a stop.
        private fun consumeDuration(): Boolean {
            if (grammar !== polish || cursor >= end || keys[cursor] != "przez") return false
            val duration = keys.subList(cursor + 1, end).joinToString(" ")
            if (!durationPattern.matches(duration)) return false
            cursor = end
            return true
        }

        private fun transferPhrase() = grammar.transfers.firstOrNull {
            cursor + it.size <= end && keys.subList(cursor, cursor + it.size) == it
        }

        // Both "from A via B to C" and "from A to C via B" mean A-B, B-C.
        private fun hubs(): List<String>? {
            val stops = mutableListOf<String>()
            while (cursor < end) {
                val phrase = transferPhrase() ?: break
                cursor += phrase.size
                stops += endpoint() ?: return null
                while (cursor + 1 < end && keys[cursor] in grammar.conjunction &&
                    keys[cursor + 1] !in grammar.boundaries) {
                    cursor++
                    stops += endpoint() ?: return null
                }
            }
            return stops
        }

        private fun leadingSubject() = cursor < end && keys[cursor] in setOf("i", "we")

        fun read(initial: String?): List<Pair<String, String>>? {
            val legs = mutableListOf<Pair<String, String>>()
            var previous = initial
            while (cursor < end) {
                if (previous != null && grammar === polish) {
                    cursor += PolishFlightNarration.transferSize(keys, cursor, end)
                }
                val bareContinuation = grammar === english && previous != null && keys[cursor] == "to"
                consume(grammar.conjunction)
                consume(grammar.transition)
                if (grammar === english && (previous != null || leadingSubject())) {
                    cursor += EnglishFlightNarration.continuationSize(keys, cursor, end)
                }
                consume(grammar.flight)
                val from = if (transferPhrase() == null && consume(grammar.from)) {
                    val origin = endpoint() ?: return null
                    if (grammar === polish) consume(PolishFlightNarration.flightVerbs)
                    origin
                } else previous ?: return null
                if (grammar === polish) {
                    if (cursor < end && keys[cursor] == "juz") cursor++
                    if (cursor < end && keys[cursor] == "bezposrednio") cursor++
                }
                if (grammar === english) consume(EnglishFlightNarration.modifiers)
                val before = hubs() ?: return null
                if (cursor >= end || keys[cursor] != grammar.to) return null
                cursor++
                val to = endpoint() ?: return null
                if (grammar === english) {
                    consume(EnglishFlightNarration.modifiers)
                    if (EnglishFlightNarration.endsWithPurpose(keys, cursor, end)) cursor = end
                }
                val after = if (consumeDuration()) emptyList() else hubs() ?: return null
                destinationsToVerify += before
                destinationsToVerify += after
                // An unqualified second "to" may introduce the purpose rather than another airport.
                if (bareContinuation) destinationsToVerify += to
                if (before.isNotEmpty() && after.isNotEmpty()) return null
                val path = listOf(from) + before + after + to
                for ((a, b) in path.zipWithNext()) {
                    if (PlaceSearchIndex.fold(a) == PlaceSearchIndex.fold(b)) return null
                    legs += a to b
                }
                previous = to
            }
            return legs.takeIf { it.isNotEmpty() }
        }
    }

    // A leap year validates Feb 29 without assigning a year to an undated memory.
    private fun monthDay(words: List<String>): Pair<String, Int>? {
        val start = words.lastIndexOf("on")
        if (start < 0 || words.size - start !in 3..7) return null
        val suffix = words.drop(start)
        val (validated, length) = date(suffix + "2000", english) ?: return null
        if (length != suffix.size + 1) return null
        return validated.takeLast(5) to suffix.size
    }

    private fun date(words: List<String>, grammar: Grammar): Pair<String, Int>? {
        val englishDate = grammar === english
        var end = words.size
        if (!englishDate && words.lastOrNull() in setOf("roku", "r")) end--
        if (end < 1) return null
        val last = words[end - 1]
        val parsed = try {
            val numeric = if (englishDate) null else numericDate.matchEntire(last)
            if (numeric != null) {
                val (d, m, y) = numeric.destructured
                end--
                LocalDate.of(y.toInt(), m.toInt(), d.toInt())
            } else if (iso.matches(last)) {
                end--
                LocalDate.parse(last)
            } else {
                if (end < 3 || !year.matches(last)) return null
                val months = if (englishDate) englishMonths else polishMonths
                val trailingMonth = months[words[end - 2]]
                val monthLast = trailingMonth != null
                if (!monthLast && !englishDate) return null
                var dayIndex = if (monthLast) end - 3 else end - 2
                if (englishDate && monthLast && words[dayIndex] == "of") dayIndex--
                val match = day.matchEntire(words.getOrNull(dayIndex) ?: return null)
                val (number, size) = when {
                    match != null -> {
                        val value = match.groupValues[1].toInt()
                        val ordinal = match.groupValues[2]
                        if (ordinal.isNotEmpty() && (!englishDate || ordinal != ordinalSuffix(value))) return null
                        value to 1
                    }
                    englishDate -> EnglishFlightNarration.ordinal(words, dayIndex) ?: return null
                    else -> PolishFlightNarration.ordinal(words, dayIndex) ?: return null
                }
                end = dayIndex + 1 - size
                if (englishDate && words.getOrNull(end - 1) == "the") end--
                if (!monthLast) end--
                val month = trailingMonth ?: months[words.getOrNull(end)] ?: return null
                LocalDate.of(last.toInt(), month, number)
            }
        } catch (_: DateTimeException) {
            return null
        }
        if (parsed.year == 0) return null
        if (englishDate && end > 0 && words[end - 1] == "on") end--
        return parsed.toString() to (words.size - end)
    }

    private fun ordinalSuffix(day: Int) = when (day) {
        1, 21, 31 -> "st"
        2, 22 -> "nd"
        3, 23 -> "rd"
        else -> "th"
    }
}
