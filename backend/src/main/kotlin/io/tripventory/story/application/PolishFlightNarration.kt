package io.tripventory.story.application

/** Only complete, affirmative cues are consumed. Keep indices into the original transcript. */
internal object PolishFlightNarration {
    val flightVerbs = setOf(
        "lecialem", "lecialam", "lecielismy", "lecialysmy",
        "polecialem", "polecialam", "polecielismy", "polecialysmy",
        "wylecialem", "wylecialam", "wylecielismy", "wylecialysmy"
    )
    private val introduction = Regex("""^(?:pamietam (?:ze|jak) |no wiec |no i |najpierw |to bylo )""")
    private const val CHANGE = "(?:przesiadl(?:[ae]m|ysmy)|przesiedlismy)"
    private val transfer = Regex(
        "^tam (?:tylko )?(?:mielismy przesiadke|mialysmy przesiadke|mial[ae]m przesiadke|" +
            "sie $CHANGE|$CHANGE sie) (?:i|na lot|w samolot) "
    )
    private val numbers = listOf(
        "pierwszego", "drugiego", "trzeciego", "czwartego", "piatego", "szostego", "siodmego",
        "osmego", "dziewiatego", "dziesiatego", "jedenastego", "dwunastego", "trzynastego",
        "czternastego", "pietnastego", "szesnastego", "siedemnastego", "osiemnastego",
        "dziewietnastego", "dwudziestego"
    ).mapIndexed { i, word -> word to i + 1 }.toMap() + ("trzydziestego" to 30)

    /** Day and the number of tokens consumed, counting backwards from the month. */
    fun ordinal(words: List<String>, index: Int): Pair<Int, Int>? {
        val number = numbers[words[index]] ?: return null
        val tens = words.getOrNull(index - 1)?.let(numbers::get)
        return when {
            tens == null -> number to 1
            tens in setOf(20, 30) && number in 1..9 -> tens + number to 2
            else -> null
        }
    }

    fun introductionSize(command: String): Int =
        introduction.find(command)?.value?.count { it == ' ' } ?: 0

    fun transferSize(words: List<String>, start: Int, end: Int): Int {
        if (start >= end || words[start] != "tam") return 0
        val phrase = words.subList(start, minOf(end, start + 7)).joinToString(" ")
        return transfer.find(phrase)?.value?.count { it == ' ' } ?: 0
    }

    fun beforeDate(words: List<String>, start: Int, end: Int): Int = when {
        end - start >= 2 && words[end - 2] == "to" && words[end - 1] == "bylo" -> end - 2
        end > start && words[end - 1] in flightVerbs -> end - 1
        else -> end
    }
}
