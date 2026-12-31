package io.tripventory.story.application

/** Match complete affirmative phrases without rewriting the transcript or its offsets. */
internal object EnglishFlightNarration {
    val prefix = Regex(
        "^(?:(?:(?:add|log|record|save) )?(?:(?:my|a|the) )?flights?|" +
            "(?:i remember )?(?:i|we) (?:flew|took a flight)|i remember flying) "
    )
    val turnaround = Regex(
        " (?:and )?(?:then )?(?:(?:the |a |our |my )?(?:return(?:ing)?(?: flight)?|flight back)|" +
            "(?:(?:i|we) )?(?:returned|flew back|came back)|back) "
    )
    private val continuation = Regex(
        "^(?:from there )?(?:(?:i|we) )?(?:flew(?: on)?|caught a (?:connecting )?flight|connected|on) "
    )

    fun continuationSize(keys: List<String>, start: Int, end: Int): Int {
        val window = keys.subList(start, minOf(end, start + 8)).joinToString(" ")
        return continuation.find(window)?.value?.count { it == ' ' }
            ?: if (window.startsWith("from there to ")) 2 else 0
    }

    val modifiers = setOf("nonstop", "non-stop", "direct", "directly")
    private val purpose = Regex("""to (?:work|see (?:my|our) (?:family|parents|friends)|attend a (?:meeting|conference))""")

    // Only consume a complete purpose at the end of the route, never an intervening clause.
    fun endsWithPurpose(keys: List<String>, start: Int, end: Int) =
        end - start in 2..4 && purpose.matches(keys.subList(start, end).joinToString(" "))

    private val ordinals = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
        "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth",
        "eighteenth", "nineteenth", "twentieth"
    ).mapIndexed { i, word -> word to i + 1 }.toMap() + ("thirtieth" to 30)

    /** Read a spoken ordinal backwards, preserving the token count for date boundaries. */
    fun ordinal(words: List<String>, last: Int): Pair<Int, Int>? {
        val word = words.getOrNull(last) ?: return null
        val unit = ordinals[word.substringAfter('-')] ?: return null
        val hyphenated = '-' in word
        val tens = if (hyphenated) word.substringBefore('-') else words.getOrNull(last - 1)
        val number = when {
            tens == "twenty" && unit <= 9 -> 20 + unit
            tens == "thirty" && unit == 1 -> 31
            hyphenated -> return null
            else -> return unit to 1
        }
        return number to if (hyphenated) 1 else 2
    }
}
