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
    val returning: Boolean
)

/** Recognize only entire, explicitly dated flight commands. Resolution belongs to the caller. */
internal object FlightCommandReader {
    private val token = Regex("""[^\s,.;:!?]+""")
    private val nameWord = Regex("""\p{L}[\p{L}\p{M}]*(?:[-'’][\p{L}\p{M}]+)*""")
    private val iso = Regex("""\d{4}-\d{2}-\d{2}""")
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
        excluded: Set<String>
    ) {
        val boundaries = excluded + conjunction + transition + flight + from + to
    }

    private val polish = Grammar(
        Regex("""^(?:(?:dodaj|no[- ]daj|zapisz) )?(?:moj |moje )?loty? """),
        Regex(""" (?:oraz |i )?(?:lot )?(?:powrotny|powrot) """),
        setOf("i", "oraz"),
        setOf("ktory", "kolejny", "dalej", "potem", "nastepnie"),
        setOf("wylot", "lot"),
        setOf("z", "ze"),
        "do",
        setOf("powrot", "powrotny", "w", "we", "na", "ale", "tez", "przez", "po", "tam",
            "zwiedzilem", "zwiedzilam", "odwiedzilem", "odwiedzilam", "bylem", "bylam", "nocleg", "pobyt")
    )
    private val english = Grammar(
        Regex("""^(?:(?:add|log|record|save) )?(?:(?:my|a|the) )?flights? """),
        Regex(""" (?:and )?(?:then )?(?:the |a )?(?:return(?:ing)?(?: flight)?|flight back|back) """),
        setOf("and"),
        setOf("then", "next", "onward", "connecting"),
        setOf("flight"),
        setOf("from"),
        "to",
        setOf("return", "returning", "back", "i", "we", "also", "but", "in", "on", "at", "for", "with", "via",
            "before", "after", "where", "visited", "stayed", "visit", "stay", "cancelled", "canceled")
    )

    fun parse(text: String): List<SpokenSegment>? {
        val words = token.findAll(text).toList()
        val keys = words.map { PlaceSearchIndex.fold(it.value) }
        val command = keys.joinToString(" ")
        val grammar = if (polish.prefix.containsMatchIn(command)) polish else english
        val prefix = grammar.prefix.find(command) ?: return null
        val prefixSize = prefix.value.count { it == ' ' }
        val turns = grammar.turnaround.findAll(command).toList()
        if (turns.size > 1) return null
        val turn = turns.singleOrNull()
        val split = turn?.let { command.take(it.range.first).count { c -> c == ' ' } + 1 } ?: words.size
        val segments = mutableListOf<SpokenSegment>()

        fun direction(start: Int, end: Int, returning: Boolean): Boolean {
            if (start >= end) return false
            val (date, dateSize) = date(keys.subList(start, end), grammar) ?: return false
            val routeEnd = end - dateSize
            val evidence = text.substring(words[if (returning) split else 0].range.first, words[end - 1].range.last + 1)
            var cursor = start
            var previous: String? = null

            fun endpoint(): String? {
                val first = cursor
                while (cursor < routeEnd && keys[cursor] !in grammar.boundaries) {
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

            fun consume(options: Set<String>): Boolean {
                if (cursor >= routeEnd || keys[cursor] !in options) return false
                cursor++
                return true
            }

            while (cursor < routeEnd) {
                consume(grammar.conjunction)
                consume(grammar.transition)
                consume(grammar.flight)
                val from = if (consume(grammar.from)) endpoint() ?: return false else previous ?: return false
                if (cursor >= routeEnd || keys[cursor] != grammar.to) return false
                cursor++
                val to = endpoint() ?: return false
                segments += SpokenSegment(from, to, date, evidence, returning)
                previous = to
            }
            return previous != null
        }

        if (!direction(prefixSize, split, false)) return null
        if (turn != null) {
            val start = split + turn.value.trim().split(' ').size
            if (!direction(start, words.size, true)) return null
        }
        return segments
    }

    private fun date(words: List<String>, grammar: Grammar): Pair<String, Int>? {
        val englishDate = grammar === english
        var end = words.size
        if (!englishDate && words.lastOrNull() in setOf("roku", "r")) end--
        if (end < 1) return null
        val last = words[end - 1]
        val parsed = try {
            if (iso.matches(last)) {
                end--
                LocalDate.parse(last)
            } else {
                if (end < 3 || !year.matches(last)) return null
                val months = if (englishDate) englishMonths else polishMonths
                val monthFirst = englishDate && words[end - 3] in months
                val first = words[end - 3]
                val second = words[end - 2]
                val month = months[if (monthFirst) first else second] ?: return null
                val match = day.matchEntire(if (monthFirst) second else first) ?: return null
                val number = match.groupValues[1].toInt()
                val ordinal = match.groupValues[2]
                if (ordinal.isNotEmpty() && (!englishDate || ordinal != ordinalSuffix(number))) return null
                end -= 3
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
