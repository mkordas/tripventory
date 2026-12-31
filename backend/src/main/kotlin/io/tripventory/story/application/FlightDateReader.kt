package io.tripventory.story.application

import io.tripventory.shared.offline.places.PlaceSearchIndex
import java.time.DateTimeException
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** Calendar validation shared by both spoken route grammars. */
internal object FlightDateReader {
    private val iso = Regex("""\d{4}-\d{2}-\d{2}""")
    private val numericDate = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{4})""")
    private val year = Regex("""\d{4}""")
    private val day = Regex("""(\d{1,2})(st|nd|rd|th)?""")

    private fun months(locale: Locale) = Month.values().associateBy {
        PlaceSearchIndex.fold(it.getDisplayName(TextStyle.FULL, locale))
    }

    private val polishMonths = months(Locale.forLanguageTag("pl"))
    private val englishMonths = months(Locale.ENGLISH)

    // A leap year validates Feb 29 without assigning a year to an undated memory.
    fun monthDay(words: List<String>): Pair<String, Int>? {
        val start = words.lastIndexOf("on")
        if (start < 0 || words.size - start !in 3..7) return null
        val suffix = words.drop(start)
        val (validated, length) = date(suffix + "2000", englishDate = true) ?: return null
        if (length != suffix.size + 1) return null
        return validated.takeLast(5) to suffix.size
    }

    fun date(words: List<String>, englishDate: Boolean): Pair<String, Int>? {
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
